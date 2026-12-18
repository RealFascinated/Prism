package cc.fascinated.prism.analytics.metrics.service;

import cc.fascinated.prism.analytics.clickhouse.maintenance.MetricDataFilter;
import cc.fascinated.prism.analytics.clickhouse.maintenance.MetricDataMaintenance;
import cc.fascinated.prism.analytics.dashboard.service.DashboardMetricReferences;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.metrics.dto.DeleteMetricsRequest;
import cc.fascinated.prism.analytics.metrics.dto.MetricDataPreviewResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricDataSelection;
import cc.fascinated.prism.analytics.metrics.dto.UnusedMetricResponse;
import cc.fascinated.prism.analytics.query.service.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.MetricNames;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Cleans up a project's metrics: finds metrics nothing reads any more, deletes them completely, and deletes the points
 * of one metric inside a time range or for chosen label values. Every operation needs the project's
 * {@link ProjectPermission#EDIT_SETTINGS} permission, and every deletion is written to the audit log.
 */
@Service
public class MetricCleanupService {

	/** A metric is unused when its newest series was last seen longer ago than this. */
	public static final Duration UNUSED_AFTER = Duration.ofDays(90);

	private final AccessService accessService;
	private final QueryRunner queryRunner;
	private final MetricDataMaintenance maintenance;
	private final MetricKindRegistry kindRegistry;
	private final DashboardMetricReferences dashboardReferences;
	private final AuditService auditService;
	private final IngestProperties ingestProperties;
	private final Clock clock;

	public MetricCleanupService(AccessService accessService, QueryRunner queryRunner,
		MetricDataMaintenance maintenance, MetricKindRegistry kindRegistry, DashboardMetricReferences dashboardReferences,
		AuditService auditService,
		IngestProperties ingestProperties, Clock clock) {
		this.accessService = accessService;
		this.queryRunner = queryRunner;
		this.maintenance = maintenance;
		this.kindRegistry = kindRegistry;
		this.dashboardReferences = dashboardReferences;
		this.auditService = auditService;
		this.ingestProperties = ingestProperties;
		this.clock = clock;
	}

	/**
	 * Lists the metrics that are safe to delete: not seen for {@link #UNUSED_AFTER} and not used by any dashboard of
	 * the project.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @return the unused metrics, longest unseen first
	 * @throws ApiException 404 or 403 from the access check, 503 {@code query_unavailable} when ClickHouse cannot answer
	 */
	public List<UnusedMetricResponse> listUnused(UUID userId, UUID projectId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		return unusedMetrics(access.project().getId());
	}

	/**
	 * Deletes metrics completely, including their series, points and rollups.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param request the metric names to delete
	 * @throws ApiException 404 {@code metric_not_found} for a name the project does not have, 409
	 *                      {@code metric_not_unused} for a metric that is in use or was seen recently, 409
	 *                      {@code project_archived}; nothing is deleted when any name fails
	 */
	public void deleteMetrics(UUID userId, UUID projectId, DeleteMetricsRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		UUID authorised = access.project().getId();
		Set<String> names = new LinkedHashSet<>(request.names());
		Set<String> existing = existingMetrics(authorised, names);
		Set<String> unused = unusedMetrics(authorised).stream().map(UnusedMetricResponse::name)
			.collect(Collectors.toSet());
		for (String name : names) {
			if (!existing.contains(name)) {
				throw metricNotFound(name);
			}
			if (!unused.contains(name)) {
				throw new ApiException(HttpStatus.CONFLICT, "metric_not_unused",
					name + " is still in use or was seen recently");
			}
		}
		maintenance.deleteMetrics(authorised, List.copyOf(names));
		kindRegistry.forget(authorised, names);
		for (String name : names) {
			auditService.record(AuditEvent.of(AuditAction.METRIC_DELETED).actor(userId)
				.org(access.project().getOrgId()).project(authorised).target(AuditTargetType.METRIC, name));
		}
	}

	/**
	 * Counts the points a data deletion would remove.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param selection the metric, range and label values
	 * @return the number of points selected, counted from the daily rollup
	 * @throws ApiException 404 {@code metric_not_found}, 400 {@code invalid_query} for a bad name, label key or range
	 */
	public MetricDataPreviewResponse previewData(UUID userId, UUID projectId, MetricDataSelection selection) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		MetricDataFilter filter = filterOf(access.project().getId(), selection);
		return new MetricDataPreviewResponse(countPoints(filter));
	}

	/**
	 * Deletes the points of a metric inside a range and for matching series. The series stay, so the metric remains in
	 * the catalogue.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param selection the metric, range and label values
	 * @throws ApiException as {@link #previewData}, plus 409 {@code project_archived}
	 */
	public void deleteData(UUID userId, UUID projectId, MetricDataSelection selection) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		UUID authorised = access.project().getId();
		MetricDataFilter filter = filterOf(authorised, selection);
		long points = countPoints(filter);
		maintenance.deletePoints(filter);
		AuditEvent event = AuditEvent.of(AuditAction.METRIC_DATA_DELETED).actor(userId)
			.org(access.project().getOrgId()).project(authorised)
			.target(AuditTargetType.METRIC, selection.metric()).detail(AuditDetailKey.POINTS, points);
		if (selection.from() != null) {
			event = event.detail(AuditDetailKey.FROM, selection.from());
		}
		if (selection.to() != null) {
			event = event.detail(AuditDetailKey.TO, selection.to());
		}
		if (selection.labels() != null && !selection.labels().isEmpty()) {
			event = event.detail(AuditDetailKey.LABELS, selection.labels());
		}
		auditService.record(event);
	}

	private List<UnusedMetricResponse> unusedMetrics(UUID projectId) {
		Instant cutoff = clock.instant().minus(UNUSED_AFTER);
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("cutoffMillis", cutoff.toEpochMilli());
		Set<String> referenced = dashboardReferences.referencedMetrics(projectId);
		List<UnusedMetricResponse> unused = new ArrayList<>();
		for (ClickHouseRow row : queryRunner.run("SELECT metric, toString(any(kind)) AS kind, "
			+ "toUnixTimestamp64Milli(max(last_seen)) AS last_seen_ms FROM metric_series "
			+ "WHERE project_id = {projectId:UUID} GROUP BY metric "
			+ "HAVING last_seen_ms < {cutoffMillis:Int64} ORDER BY last_seen_ms, metric", parameters, Map.of())) {
			if (!referenced.contains(row.getString("metric"))) {
				unused.add(new UnusedMetricResponse(row.getString("metric"), row.getString("kind"),
					Instant.ofEpochMilli(row.getLong("last_seen_ms")), 0));
			}
		}
		if (unused.isEmpty()) {
			return unused;
		}
		Map<String, Long> points = new LinkedHashMap<>();
		for (ClickHouseRow row : queryRunner.run("SELECT metric, sum(observation_count) AS points FROM metric_samples_1d "
			+ "WHERE project_id = {projectId:UUID} AND metric IN {metrics:Array(String)} GROUP BY metric",
			Map.of("projectId", projectId.toString(),
				"metrics", unused.stream().map(UnusedMetricResponse::name).toList()),
			Map.of())) {
			points.put(row.getString("metric"), row.getLong("points"));
		}
		return unused.stream().map(metric -> new UnusedMetricResponse(metric.name(), metric.kind(),
			metric.lastSeen(), points.getOrDefault(metric.name(), 0L))).toList();
	}

	private Set<String> existingMetrics(UUID projectId, Set<String> names) {
		Set<String> existing = new LinkedHashSet<>();
		for (ClickHouseRow row : queryRunner.run("SELECT DISTINCT metric FROM metric_series "
			+ "WHERE project_id = {projectId:UUID} AND metric IN {metrics:Array(String)}",
			Map.of("projectId", projectId.toString(), "metrics", List.copyOf(names)), Map.of())) {
			existing.add(row.getString("metric"));
		}
		return existing;
	}

	/**
	 * Counts from the daily rollup, which is kept forever, so history older than the raw retention is included. A
	 * range counts whole days: a day is selected when it starts inside the range, as in {@code deletePoints}.
	 */
	private long countPoints(MetricDataFilter filter) {
		return queryRunner.run("SELECT sum(observation_count) AS points FROM metric_samples_1d WHERE "
			+ filter.rollupCondition(),
			filter.parameters(), Map.of()).getFirst().getLong("points");
	}

	private MetricDataFilter filterOf(UUID projectId, MetricDataSelection selection) {
		if (!MetricNames.isValid(selection.metric(), ingestProperties.maxMetricNameLength())) {
			throw invalid("metric must be a metric name from the metrics list");
		}
		if (selection.from() != null && selection.to() != null && !selection.from().isBefore(selection.to())) {
			throw invalid("from must be before to");
		}
		Map<String, String> labels = selection.labels() == null ? Map.of() : selection.labels();
		for (String key : labels.keySet()) {
			if (!PropertyKeys.isValid(key, ingestProperties.maxPropertyKeyLength())) {
				throw invalid("label keys must be letters, digits and underscores, not starting with a digit");
			}
		}
		if (existingMetrics(projectId, Set.of(selection.metric())).isEmpty()) {
			throw metricNotFound(selection.metric());
		}
		return MetricDataFilter.of(projectId, selection.metric(), selection.from(), selection.to(), labels);
	}

	private static ApiException metricNotFound(String metric) {
		return new ApiException(HttpStatus.NOT_FOUND, "metric_not_found", "No metric named " + metric + " in this project");
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_query", message);
	}
}
