package cc.fascinated.prism.analytics.ingest.service;

import cc.fascinated.prism.identity.apikey.model.ApiKeyPrincipal;
import cc.fascinated.prism.identity.apikey.service.ApiKeyAuthenticator;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.analytics.ingest.clickhouse.EventWriter;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.IngestResponse;
import cc.fascinated.prism.analytics.ingest.validation.EventValidator;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.ingest.validation.ValidationResult;
import cc.fascinated.prism.analytics.usage.service.UsageCounters;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Orchestrates one ingest request: authenticate, validate the batch envelope, validate each event, then write the
 * accepted events to ClickHouse in one insert.
 */
@Service
public class IngestService {

	/** Cheap shape check that turns away random bearer tokens before they cost a Postgres lookup. */
	private static final Pattern KEY_FORMAT = Pattern.compile("prism_[A-Za-z0-9_-]{1,120}");

	private final JsonMapper jsonMapper;
	private final ApiKeyAuthenticator authenticator;
	private final EventValidator eventValidator;
	private final EventWriter eventWriter;
	private final IngestProperties properties;
	private final UsageCounters usageCounters;
	private final IngestMetrics ingestMetrics;
	private final Clock clock;

	public IngestService(JsonMapper jsonMapper, ApiKeyAuthenticator authenticator, EventValidator eventValidator,
		EventWriter eventWriter, IngestProperties properties,
		UsageCounters usageCounters, IngestMetrics ingestMetrics, Clock clock) {
		this.jsonMapper = jsonMapper;
		this.authenticator = authenticator;
		this.eventValidator = eventValidator;
		this.eventWriter = eventWriter;
		this.properties = properties;
		this.usageCounters = usageCounters;
		this.ingestMetrics = ingestMetrics;
		this.clock = clock;
	}

	/**
	 * Authenticates a request that sends its key in the {@code Authorization} header, before its body is read, so an
	 * unauthenticated caller never makes the server buffer or parse a body.
	 *
	 * @param authorization value of the {@code Authorization} header, or {@code null}
	 * @param origin        value of the {@code Origin} header, or {@code null}
	 * @return the principal, or {@code null} when there is no {@code Authorization} header and the key has to come
	 *         from the body (PUBLIC keys only, which always need an {@code Origin})
	 * @throws ApiException 401 {@code invalid_key} / 403 {@code project_archived}
	 */
	public ApiKeyPrincipal authenticateHeader(String authorization, String origin) {
		if (authorization == null) {
			if (origin == null || origin.isBlank()) {
				throw invalidKey();
			}
			return null;
		}
		return authenticate(bearerToken(authorization), false, origin);
	}

	/**
	 * Authenticates a PUBLIC key sent as {@code api_key} in the body. The caller has already enforced the size limit.
	 *
	 * @param body   the decompressed request body, possibly empty
	 * @param origin value of the {@code Origin} header
	 * @return the principal
	 * @throws ApiException 401 {@code invalid_key} when the body carries no usable key
	 */
	public ApiKeyPrincipal authenticateBody(byte[] body, String origin) {
		return authenticate(bodyKey(body), true, origin);
	}

	/**
	 * Processes one authenticated batch.
	 *
	 * @param principal   the caller, from {@link #authenticateHeader} or {@link #authenticateBody}
	 * @param body        the decompressed request body
	 * @param bodyFailure why the body could not be read, or {@code null}
	 * @return accepted count and the rejected events
	 * @throws ApiException for every request-level failure of the ingest contract
	 */
	public IngestResponse ingest(ApiKeyPrincipal principal, byte[] body, ApiException bodyFailure) {
		Instant receivedAt = clock.instant();
		usageCounters.recordBatch(principal.projectId(), body.length);
		ingestMetrics.recordBatch(body.length);
		if (bodyFailure != null) {
			throw bodyFailure;
		}

		JsonNode root = null;
		try {
			root = jsonMapper.readTree(body);
		} catch (JacksonException exception) {
			// Reported as invalid_batch below.
		}
		if (root == null || !root.isObject()) {
			throw invalidBatch("The body must be a JSON object");
		}
		UUID batchId = parseBatchId(root.get("batch_id"));
		Instant sentAt = parseSentAt(root.get("sent_at"));
		JsonNode events = root.get("events");
		if (events == null || !events.isArray() || events.isEmpty() || events.size() > properties.maxEventsPerBatch()) {
			throw invalidBatch("events must be an array of 1 to " + properties.maxEventsPerBatch() + " events");
		}

		ValidationResult result = eventValidator.validate(events, receivedAt, Duration.between(sentAt, receivedAt));
		if (!result.accepted().isEmpty()) {
			eventWriter.write(principal.projectId(), principal.retentionDays(), receivedAt, result.accepted(),
				deduplicationToken(principal.projectId(), batchId));
		}
		usageCounters.recordEvents(principal.projectId(), result.accepted().size(), result.rejected().size());
		ingestMetrics.recordEvents(result.accepted().size(), result.rejected());
		return new IngestResponse(result.accepted().size(), result.rejected());
	}

	/**
	 * Stores events that Prism produced itself in a project, straight through the writer: there is no API key, no
	 * request and no validation, because the caller builds well-formed events. They count in the project's usage like
	 * any other, but not in the instance-wide ingest meters, which describe what clients send.
	 *
	 * @param projectId the project that receives the events
	 * @param retentionDays the project's retention, written to every row
	 * @param events the events, never empty
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert
	 */
	public void ingestInternal(UUID projectId, int retentionDays, List<ValidatedEvent> events) {
		eventWriter.write(projectId, retentionDays, clock.instant(), events,
			deduplicationToken(projectId, UUID.randomUUID()));
		usageCounters.recordBatch(projectId, 0);
		usageCounters.recordEvents(projectId, events.size(), 0);
	}

	private ApiKeyPrincipal authenticate(String key, boolean keyFromBody, String origin) {
		if (key == null || !KEY_FORMAT.matcher(key).matches()) {
			throw invalidKey();
		}
		return authenticator.authenticate(key, keyFromBody, origin);
	}

	private String bodyKey(byte[] body) {
		try (JsonParser parser = jsonMapper.createParser(body)) {
			if (parser.nextToken() != JsonToken.START_OBJECT) {
				return null;
			}
			while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
				String name = parser.currentName();
				JsonToken value = parser.nextToken();
				if ("api_key".equals(name) && value == JsonToken.VALUE_STRING) {
					return parser.getString();
				}
				parser.skipChildren();
			}
		} catch (JacksonException exception) {
			return null;
		}
		return null;
	}

	private static ApiException invalidKey() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_key", "The API key is not valid for this request");
	}

	private static String bearerToken(String authorization) {
		if (authorization == null || authorization.length() < 7
			|| !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
			return null;
		}
		return authorization.substring(7).trim();
	}

	private static UUID parseBatchId(JsonNode node) {
		if (node == null || !node.isString()) {
			throw invalidBatch("batch_id must be a UUID v4 or v7 string");
		}
		try {
			UUID batchId = UUID.fromString(node.stringValue());
			if ((batchId.version() != 4 && batchId.version() != 7) || batchId.variant() != 2) {
				throw invalidBatch("batch_id must be a UUID v4 or v7 string");
			}
			return batchId;
		} catch (IllegalArgumentException exception) {
			throw invalidBatch("batch_id must be a UUID v4 or v7 string");
		}
	}

	private static Instant parseSentAt(JsonNode node) {
		if (node == null || !node.isString()) {
			throw invalidBatch("sent_at must be an RFC 3339 timestamp");
		}
		try {
			return OffsetDateTime.parse(node.stringValue()).toInstant();
		} catch (DateTimeParseException exception) {
			throw invalidBatch("sent_at must be an RFC 3339 timestamp");
		}
	}

	private static ApiException invalidBatch(String detail) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_batch", detail);
	}

	/**
	 * Derives the ClickHouse deduplication token of a batch. Namespaced by project so two projects can never collide on
	 * a client-chosen batch id.
	 *
	 * @param projectId the project the batch belongs to
	 * @param batchId   the client-chosen batch id
	 * @return the SHA-256 hex digest of the namespaced batch id
	 */
	private static String deduplicationToken(UUID projectId, UUID batchId) {
		return HashUtils.sha256Hex(projectId.toString().toLowerCase(Locale.ROOT) + ":" + batchId.toString().toLowerCase(Locale.ROOT));
	}
}
