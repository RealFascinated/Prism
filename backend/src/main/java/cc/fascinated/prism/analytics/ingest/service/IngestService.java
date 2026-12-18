package cc.fascinated.prism.analytics.ingest.service;

import cc.fascinated.prism.identity.apikey.model.ApiKeyPrincipal;
import cc.fascinated.prism.identity.apikey.service.ApiKeyAuthenticator;
import cc.fascinated.prism.identity.apikey.service.ApiKeyGenerator;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.web.BearerTokens;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.common.time.Rfc3339;
import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildGate;
import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorMaintenance;
import cc.fascinated.prism.analytics.ingest.clickhouse.EventWriter;
import cc.fascinated.prism.analytics.ingest.clickhouse.MetricWriter;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.IngestBody;
import cc.fascinated.prism.analytics.ingest.dto.IngestResponse;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.validation.ActorBatchContext;
import cc.fascinated.prism.analytics.ingest.validation.ManagedKeyCheck;
import cc.fascinated.prism.analytics.ingest.validation.EventValidator;
import cc.fascinated.prism.analytics.ingest.validation.MetricValidationResult;
import cc.fascinated.prism.analytics.ingest.validation.MetricValidator;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.ingest.validation.ValidationResult;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.ManagedKey;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.usage.service.UsageCounters;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Orchestrates one ingest request: authenticate, validate the batch envelope, validate each event and metric point, then
 * write the accepted events and metric points to ClickHouse.
 */
@Service
public class IngestService {

	private static final Logger LOGGER = LoggerFactory.getLogger(IngestService.class);

	private final JsonMapper jsonMapper;
	private final ApiKeyAuthenticator authenticator;
	private final EventValidator eventValidator;
	private final ActorKindService actorKindService;
	private final ActorMaintenance actorMaintenance;
	private final EventsRebuildGate eventsRebuildGate;
	private final PackRegistry packRegistry;
	private final EventWriter eventWriter;
	private final MetricValidator metricValidator;
	private final MetricSeriesResolver metricSeriesResolver;
	private final ManagedKeyRegistries managedKeyRegistries;
	private final MetricWriter metricWriter;
	private final IngestProperties properties;
	private final UsageCounters usageCounters;
	private final IngestMetrics ingestMetrics;
	private final Clock clock;

	public IngestService(JsonMapper jsonMapper, ApiKeyAuthenticator authenticator, EventValidator eventValidator,
		ActorKindService actorKindService, ActorMaintenance actorMaintenance, EventsRebuildGate eventsRebuildGate,
		PackRegistry packRegistry,
		EventWriter eventWriter, MetricValidator metricValidator, MetricSeriesResolver metricSeriesResolver,
		MetricWriter metricWriter, IngestProperties properties,
		UsageCounters usageCounters, IngestMetrics ingestMetrics, ManagedKeyRegistries managedKeyRegistries, Clock clock) {
		this.managedKeyRegistries = managedKeyRegistries;
		this.jsonMapper = jsonMapper;
		this.authenticator = authenticator;
		this.eventValidator = eventValidator;
		this.actorKindService = actorKindService;
		this.actorMaintenance = actorMaintenance;
		this.eventsRebuildGate = eventsRebuildGate;
		this.packRegistry = packRegistry;
		this.eventWriter = eventWriter;
		this.metricValidator = metricValidator;
		this.metricSeriesResolver = metricSeriesResolver;
		this.metricWriter = metricWriter;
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
		return authenticate(BearerTokens.of(authorization), false, origin);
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
	 * @param principal      the caller, from {@link #authenticateHeader} or {@link #authenticateBody}
	 * @param body           the request body as read off the wire
	 * @param browserAddress the browser's address from a trusted forwarding header, used only for country on events that
	 *                       enrich it; empty for SECRET keys and for requests without a trusted address
	 * @return accepted counts and the rejected events and metric points
	 * @throws ApiException for every request-level failure of the ingest contract, including a body that could not be
	 *         read
	 */
	public IngestResponse ingest(ApiKeyPrincipal principal, IngestBody body, Optional<String> browserAddress) {
		Instant receivedAt = clock.instant();
		usageCounters.recordBatch(principal.projectId(), body.bytes().length);
		ingestMetrics.recordBatch(body.bytes().length);
		try {
			return process(principal, body, receivedAt, browserAddress);
		} catch (ApiException exception) {
			ingestMetrics.recordBatchRejected(exception.getCode());
			throw exception;
		}
	}

	private IngestResponse process(ApiKeyPrincipal principal, IngestBody body, Instant receivedAt,
		Optional<String> browserAddress) {
		if (body.failure() != null) {
			throw body.failure();
		}
		JsonNode root = readRoot(body.bytes());
		Map<String, ActorRules> rulesByKind = actorKindService.resolveForIngest(principal.projectId(), actorKindsOf(root));
		if (root == null || !root.isObject()) {
			throw invalidBatch("The body must be a JSON object");
		}
		UUID batchId = parseBatchId(root.get("batch_id"));
		Instant sentAt = parseSentAt(root.get("sent_at"));
		JsonNode events = root.get("events");
		JsonNode metrics = root.get("metrics");
		if (metrics == null || metrics.isNull()) {
			if (events == null || !events.isArray() || events.isEmpty()
				|| events.size() > properties.maxEventsPerBatch()) {
				throw invalidBatch("events must be an array of 1 to " + properties.maxEventsPerBatch() + " events");
			}
			metrics = null;
		} else {
			if (!metrics.isArray() || (events != null && !events.isNull() && !events.isArray())) {
				throw invalidBatch("events and metrics must be arrays");
			}
			int itemCount = metrics.size() + (events == null || events.isNull() ? 0 : events.size());
			if (itemCount == 0 || itemCount > properties.maxEventsPerBatch()) {
				throw invalidBatch("events and metrics together must be 1 to " + properties.maxEventsPerBatch()
					+ " items");
			}
		}

		Duration skew = Duration.between(sentAt, receivedAt);
		String token = deduplicationToken(principal.projectId(), batchId);
		ValidationResult result = events == null || events.isNull()
			? new ValidationResult(List.of(), List.of())
			: eventValidator.validate(events, receivedAt, skew, actorBatch(principal, rulesByKind, browserAddress));
		if (!result.accepted().isEmpty()) {
			eventWriter.write(principal.projectId(), principal.retentionDays(), receivedAt, result.accepted(), token);
		}
		usageCounters.recordEvents(principal.projectId(), result.accepted().size(), result.rejected().size());
		ingestMetrics.recordEvents(result.accepted().size(), result.rejected());
		if (metrics == null) {
			return new IngestResponse(result.accepted().size(), result.rejected(), 0, 0, List.of());
		}

		Map<String, ManagedKeyRegistry> managedKeys = managedKeysOf(packRegistry.require(principal.projectType()));
		MetricValidationResult metricResult = ManagedKeyCheck.withoutUnregisteredMetrics(principal.projectId(),
			managedKeys, metricValidator.validate(metrics, receivedAt, skew));
		ResolvedMetrics resolved = metricSeriesResolver.resolve(principal.projectId(), metricResult.accepted(),
			managedKeys.keySet());
		if (!resolved.points().isEmpty()) {
			metricWriter.write(principal.projectId(), receivedAt, resolved, token);
		}
		usageCounters.recordMetrics(principal.projectId(), resolved.points().size());
		List<RejectedMetric> rejectedMetrics = new ArrayList<>(metricResult.rejected());
		rejectedMetrics.addAll(resolved.rejected());
		rejectedMetrics.sort(Comparator.comparingInt(RejectedMetric::index));
		ingestMetrics.recordMetricsRejected(rejectedMetrics);
		return new IngestResponse(result.accepted().size(), result.rejected(), resolved.points().size(),
			resolved.overflowed(), rejectedMetrics);
	}

	/**
	 * Parses the body without judging it yet, so the fence is checked before any error of the body is reported.
	 *
	 * @param body the request body
	 * @return the parsed body, or {@code null} when it is not JSON
	 */
	private JsonNode readRoot(byte[] body) {
		try {
			return jsonMapper.readTree(body);
		} catch (JacksonException exception) {
			return null;
		}
	}

	/**
	 * Lists every well-formed actor kind the batch's events name, so their rules are read in the same lookup as the fence.
	 *
	 * @param root the parsed body, or {@code null}
	 * @return the kind names, empty when the body has no usable {@code events} array
	 */
	private static Set<String> actorKindsOf(JsonNode root) {
		JsonNode events = root != null && root.isObject() ? root.get("events") : null;
		if (events == null || !events.isArray()) {
			return Set.of();
		}
		Set<String> kinds = new HashSet<>();
		for (JsonNode event : events) {
			JsonNode kind = event.isObject() ? event.get("actor_kind") : null;
			if (kind != null && kind.isString() && ActorKindNames.isWellFormed(kind.stringValue())) {
				kinds.add(kind.stringValue());
			}
		}
		return kinds;
	}

	/**
	 * Resolves what the batch's events need from the project: the published rules of the actor kinds they name and the
	 * event catalogue of the project's pack.
	 *
	 * @param principal      the authenticated key, which carries the project and its type
	 * @param rulesByKind    the published rules of the kinds the batch names
	 * @param browserAddress the browser address the request carried, or empty
	 * @return the batch context for the event validator
	 */
	private ActorBatchContext actorBatch(ApiKeyPrincipal principal, Map<String, ActorRules> rulesByKind,
		Optional<String> browserAddress) {
		ProjectPack pack = packRegistry.require(principal.projectType());
		Map<String, EventDescriptor> eventsByName = pack.events().stream()
			.collect(Collectors.toMap(EventDescriptor::name, Function.identity()));
		return new ActorBatchContext(principal.kind(), rulesByKind, eventsByName, pack.propertySchemas(), browserAddress,
			principal.projectId(), managedKeysOf(pack), managedKeyOwnersOf(pack));
	}

	/**
	 * Resolves the registry of each managed key a pack declares, so the batch can check the values against them.
	 *
	 * @param pack the project's pack
	 * @return the registry of each managed key, keyed by key
	 */
	private Map<String, ManagedKeyRegistry> managedKeysOf(ProjectPack pack) {
		Map<String, ManagedKeyRegistry> managedKeys = new LinkedHashMap<>();
		for (ManagedKey managed : pack.managedKeys()) {
			managedKeys.put(managed.key(), managedKeyRegistries.require(managed.registry()));
		}
		return managedKeys;
	}

	/**
	 * Resolves the event property that must name the owner of each managed key that declares one.
	 *
	 * @param pack the project's pack
	 * @return the owner property of each owned managed key, keyed by key
	 */
	private static Map<String, String> managedKeyOwnersOf(ProjectPack pack) {
		Map<String, String> owners = new LinkedHashMap<>();
		for (ManagedKey managed : pack.managedKeys()) {
			if (managed.owner() != null) {
				owners.put(managed.key(), managed.owner());
			}
		}
		return owners;
	}

	/**
	 * Stores events and metric points that Prism produced itself in a project, straight through the writers: there is
	 * no API key, no request and no validation of the input, because the caller builds well-formed points. Series
	 * limits still apply. They count in the project's usage like any other, but not in the instance-wide ingest meters,
	 * which describe what clients send.
	 * <p>
	 * The token makes a retry of the same batch a replay, so a batch that failed halfway can be sent again.
	 *
	 * @param projectId the project that receives the data
	 * @param retentionDays the project's retention, written to every event
	 * @param batchToken identifies the batch across retries
	 * @param events the events, may be empty
	 * @param metrics the metric points, may be empty
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503 {@code ingest_paused}
	 *                      while the events table is swapped
	 */
	public void ingestInternal(UUID projectId, int retentionDays, UUID batchToken, List<ValidatedEvent> events,
		List<ValidatedMetric> metrics) {
		eventsRebuildGate.requireIngestOpen();
		actorMaintenance.requireOpen(projectId);
		Instant receivedAt = clock.instant();
		String token = deduplicationToken(projectId, batchToken);
		if (!events.isEmpty()) {
			eventWriter.write(projectId, retentionDays, receivedAt, events, token);
		}
		ResolvedMetrics resolved = metricSeriesResolver.resolve(projectId, metrics, Set.of());
		if (!resolved.points().isEmpty()) {
			metricWriter.write(projectId, receivedAt, resolved, token);
		}
		if (!resolved.rejected().isEmpty()) {
			LOGGER.warn("Prism's own metrics were refused: {}", resolved.rejected());
		}
		usageCounters.recordBatch(projectId, 0);
		usageCounters.recordEvents(projectId, events.size(), 0);
		usageCounters.recordMetrics(projectId, resolved.points().size());
	}

	private ApiKeyPrincipal authenticate(String key, boolean keyFromBody, String origin) {
		if (!ApiKeyGenerator.looksLikeKey(key)) {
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
			return Rfc3339.parse(node.stringValue());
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
		return HashUtils.sha256Hex(projectId + ":" + batchId);
	}
}
