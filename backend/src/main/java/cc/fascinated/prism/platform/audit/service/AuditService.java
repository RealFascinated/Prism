package cc.fascinated.prism.platform.audit.service;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.OrgPermission;
import cc.fascinated.prism.platform.audit.config.AuditProperties;
import cc.fascinated.prism.platform.audit.dto.AuditEventPage;
import cc.fascinated.prism.platform.audit.dto.AuditEventResponse;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditQuery;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.text.Strings;
import cc.fascinated.prism.common.web.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes and reads the audit log. Callers describe the event; the client address and user agent come from the
 * current request and the actor's address from the account, so a call site is one line. The log is append-only.
 */
@Service
public class AuditService {

	private static final int MAX_USER_AGENT_LENGTH = 512;
	private static final int MAX_DETAIL_VALUE_LENGTH = 200;
	private static final int PURGE_BATCH_SIZE = 1_000;
	private static final String CURSOR_SEPARATOR = "|";

	private final JdbcClient jdbcClient;
	private final AccessService accessService;
	private final ClientIpResolver clientIpResolver;
	private final AuditProperties properties;
	private final JsonMapper jsonMapper;
	private final Clock clock;

	public AuditService(JdbcClient jdbcClient, AccessService accessService, ClientIpResolver clientIpResolver, AuditProperties properties,
		JsonMapper jsonMapper, Clock clock) {
		this.jdbcClient = jdbcClient;
		this.accessService = accessService;
		this.clientIpResolver = clientIpResolver;
		this.properties = properties;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	/**
	 * Records an event in the caller's transaction, so a change that rolls back leaves no event behind. Outside a
	 * transaction it is written in its own.
	 *
	 * @param event what happened
	 */
	@Transactional
	public void record(AuditEvent event) {
		insert(event);
	}

	/**
	 * Records an event in a transaction of its own, so it survives the caller's rollback. For failures such as a
	 * wrong password, where the request fails but the attempt must stay on record.
	 *
	 * @param event what happened
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void recordIndependently(AuditEvent event) {
		insert(event);
	}

	/**
	 * Lists the events of one org for its owners and admins.
	 *
	 * @param userId the acting user
	 * @param orgId the org
	 * @param query the filters and page position
	 * @return one page and the cursor of the next one
	 * @throws ApiException 404 {@code org_not_found} for a non-member, 403 {@code forbidden} for a plain member, 400
	 * {@code invalid_audit_query}
	 */
	@Transactional(readOnly = true)
	public AuditEventPage listForOrg(UUID userId, UUID orgId, AuditQuery query) {
		accessService.requireOrgPermission(userId, orgId, OrgPermission.VIEW_AUDIT_LOG);
		return list(orgId, query);
	}

	/**
	 * Lists events newest first with keyset pagination on {@code (created_at, id)}.
	 *
	 * @param orgId the org whose events are listed
	 * @param query the filters and page position
	 * @return one page and the cursor of the next one
	 * @throws ApiException 400 {@code invalid_audit_query} for a bad limit, prefix, time range or cursor
	 */
	private AuditEventPage list(UUID orgId, AuditQuery query) {
		int limit = query.limit() == null ? properties.defaultLimit() : query.limit();
		if (limit < 1 || limit > properties.maxLimit()) {
			throw invalidQuery("The limit must be between 1 and " + properties.maxLimit());
		}
		if (query.actionPrefix() != null && query.actionPrefix().length() > properties.maxPrefixLength()) {
			throw invalidQuery("The action prefix is too long");
		}
		if (query.from() != null && query.to() != null && !query.from().isBefore(query.to())) {
			throw invalidQuery("The start time must be before the end time");
		}
		StringBuilder sql = new StringBuilder("""
			SELECT a.id, a.action, a.actor_user_id, u.display_name AS actor_name, a.actor_email, a.org_id,
				a.project_id, a.target_type, a.target_id, a.detail::text AS detail, host(a.ip) AS ip, a.user_agent,
				a.created_at
			FROM audit_events a LEFT JOIN users u ON u.id = a.actor_user_id
			WHERE TRUE""");
		Map<String, Object> parameters = new LinkedHashMap<>();
		addFilter(sql, parameters, orgId, "a.org_id = :orgId", "orgId");
		addFilter(sql, parameters, query.projectId(), "a.project_id = :projectId", "projectId");
		addFilter(sql, parameters, query.actorUserId(), "a.actor_user_id = :actorUserId", "actorUserId");
		if (query.actionPrefix() != null && !query.actionPrefix().isEmpty()) {
			addFilter(sql, parameters, escapeLike(query.actionPrefix()) + "%", "a.action LIKE :actionPrefix ESCAPE '\\'",
				"actionPrefix");
		}
		addFilter(sql, parameters, query.from() == null ? null : toOffset(query.from()), "a.created_at >= :from",
			"from");
		addFilter(sql, parameters, query.to() == null ? null : toOffset(query.to()), "a.created_at < :to", "to");
		if (query.cursor() != null && !query.cursor().isEmpty()) {
			String[] position = decodeCursor(query.cursor());
			parameters.put("cursorTime", position[0]);
			parameters.put("cursorId", position[1]);
			sql.append(" AND (a.created_at, a.id) < (CAST(:cursorTime AS timestamptz), CAST(:cursorId AS uuid))");
		}
		sql.append(" ORDER BY a.created_at DESC, a.id DESC LIMIT :limit");
		parameters.put("limit", limit + 1);
		List<AuditEventResponse> rows = new ArrayList<>(jdbcClient.sql(sql.toString()).params(parameters)
			.query((resultSet, rowNumber) -> new AuditEventResponse(resultSet.getObject("id", UUID.class),
				resultSet.getString("action"), resultSet.getObject("actor_user_id", UUID.class),
				resultSet.getString("actor_name"), resultSet.getString("actor_email"),
				resultSet.getObject("org_id", UUID.class), resultSet.getObject("project_id", UUID.class),
				resultSet.getString("target_type"), resultSet.getString("target_id"),
				jsonMapper.readTree(resultSet.getString("detail")), resultSet.getString("ip"),
				resultSet.getString("user_agent"),
				resultSet.getObject("created_at", OffsetDateTime.class).toInstant())).list());
		if (rows.size() <= limit) {
			return new AuditEventPage(rows, null);
		}
		rows.removeLast();
		AuditEventResponse last = rows.getLast();
		return new AuditEventPage(rows, encodeCursor(last.createdAt(), last.id()));
	}

	/**
	 * Deletes events older than the retention, oldest first in bounded batches. Each batch runs in its own
	 * transaction, so a catch-up purge never holds one long transaction.
	 *
	 * @return how many events were deleted
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public int purgeExpired() {
		OffsetDateTime cutoff = toOffset(clock.instant().minus(properties.retention()));
		int deleted = 0;
		while (true) {
			int batch = jdbcClient.sql("""
				DELETE FROM audit_events
				WHERE id IN (
					SELECT id FROM audit_events
					WHERE created_at < :cutoff
					ORDER BY created_at, id
					LIMIT :batchSize
				)
				""").param("cutoff", cutoff).param("batchSize", PURGE_BATCH_SIZE).update();
			deleted += batch;
			if (batch < PURGE_BATCH_SIZE) {
				return deleted;
			}
		}
	}

	private void insert(AuditEvent event) {
		HttpServletRequest request = currentRequest();
		Map<String, String> detail = new LinkedHashMap<>();
		for (Map.Entry<AuditDetailKey, String> entry : event.detail().entrySet()) {
			detail.put(entry.getKey().value(), Strings.truncate(entry.getValue(), MAX_DETAIL_VALUE_LENGTH));
		}
		jdbcClient.sql("""
			INSERT INTO audit_events (created_at, actor_user_id, actor_email, org_id, project_id, action, target_type,
				target_id, detail, ip, user_agent)
			SELECT :createdAt, :actorUserId,
				CASE WHEN CAST(:actorEmail AS text) IS NULL AND CAST(:actorUserId AS uuid) IS NOT NULL
					THEN (SELECT u.email::text FROM users u WHERE u.id = CAST(:actorUserId AS uuid))
					ELSE CAST(:actorEmail AS text) END,
				:orgId, :projectId, :action, :targetType, :targetId, CAST(:detail AS jsonb), CAST(:ip AS inet),
				:userAgent""")
			.param("createdAt", toOffset(clock.instant()))
			.param("actorUserId", event.actorUserId())
			.param("actorEmail", event.actorEmail())
			.param("orgId", event.orgId())
			.param("projectId", event.projectId())
			.param("action", event.action().value())
			.param("targetType", event.targetType() == null ? null : event.targetType().value())
			.param("targetId", event.targetId())
			.param("detail", jsonMapper.writeValueAsString(detail))
			.param("ip", request == null ? null : stripScope(clientIpResolver.resolve(request)))
			.param("userAgent", request == null ? null : Strings.truncate(request.getHeader("User-Agent"), MAX_USER_AGENT_LENGTH))
			.update();
	}

	private static HttpServletRequest currentRequest() {
		return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
			? attributes.getRequest() : null;
	}

	private static void addFilter(StringBuilder sql, Map<String, Object> parameters, Object value, String condition,
		String parameterName) {
		if (value != null) {
			sql.append(" AND ").append(condition);
			parameters.put(parameterName, value);
		}
	}

	private static String escapeLike(String text) {
		return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static String stripScope(String address) {
		int scope = address.indexOf('%');
		return scope < 0 ? address : address.substring(0, scope);
	}

	private static OffsetDateTime toOffset(Instant instant) {
		return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	private static String encodeCursor(Instant createdAt, UUID id) {
		return Base64.getUrlEncoder().withoutPadding()
			.encodeToString((createdAt + CURSOR_SEPARATOR + id).getBytes(StandardCharsets.UTF_8));
	}

	private static String[] decodeCursor(String cursor) {
		try {
			String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			String[] parts = decoded.split("\\" + CURSOR_SEPARATOR, 2);
			if (parts.length != 2) {
				throw invalidQuery("The cursor is not valid");
			}
			return new String[] {Instant.parse(parts[0]).toString(), UUID.fromString(parts[1]).toString()};
		} catch (IllegalArgumentException | DateTimeParseException invalidCursor) {
			throw invalidQuery("The cursor is not valid");
		}
	}

	private static ApiException invalidQuery(String detail) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_audit_query", detail);
	}
}
