package cc.fascinated.prism.ingest.service;

import cc.fascinated.prism.apikey.model.ApiKeyPrincipal;
import cc.fascinated.prism.apikey.service.ApiKeyAuthenticator;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.ingest.clickhouse.EventWriter;
import cc.fascinated.prism.ingest.config.IngestProperties;
import cc.fascinated.prism.ingest.dto.IngestResponse;
import cc.fascinated.prism.ingest.validation.EventValidator;
import cc.fascinated.prism.ingest.validation.ValidationResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Orchestrates one ingest request: authenticate, validate the batch envelope, validate each event, then write the
 * accepted events to ClickHouse in one insert.
 */
@Service
public class IngestService {

	private final JsonMapper jsonMapper;
	private final ApiKeyAuthenticator authenticator;
	private final EventValidator eventValidator;
	private final EventWriter eventWriter;
	private final IngestProperties properties;
	private final Clock clock;

	public IngestService(JsonMapper jsonMapper, ApiKeyAuthenticator authenticator, EventValidator eventValidator,
		EventWriter eventWriter, IngestProperties properties,
		Clock clock) {
		this.jsonMapper = jsonMapper;
		this.authenticator = authenticator;
		this.eventValidator = eventValidator;
		this.eventWriter = eventWriter;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Processes one batch.
	 *
	 * @param authorization value of the {@code Authorization} header, or {@code null}
	 * @param origin        value of the {@code Origin} header, or {@code null}
	 * @param body          the decompressed request body
	 * @return accepted count and the rejected events
	 * @throws ApiException for every request-level failure of the ingest contract
	 */
	public IngestResponse ingest(String authorization, String origin, byte[] body) {
		Instant receivedAt = clock.instant();
		JsonNode root = null;
		try {
			root = jsonMapper.readTree(body);
		} catch (JacksonException exception) {
			// Reported as invalid_batch only after the key was checked, so unauthenticated callers learn nothing.
		}
		boolean keyFromBody = false;
		String key = bearerToken(authorization);
		if (key == null && authorization == null && root != null && root.isObject()) {
			JsonNode bodyKey = root.get("api_key");
			if (bodyKey != null && bodyKey.isString()) {
				key = bodyKey.stringValue();
				keyFromBody = true;
			}
		}
		ApiKeyPrincipal principal = authenticator.authenticate(key, keyFromBody, origin);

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
		return new IngestResponse(result.accepted().size(), result.rejected());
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
