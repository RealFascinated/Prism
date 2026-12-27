package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorSampleSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.actor.ActorSample;
import cc.fascinated.prism.analytics.query.dto.actor.ActorSample.ActorSampleGroup;
import cc.fascinated.prism.analytics.query.dto.actor.ActorSampleRequest;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Answers a numeric sample request: one event property's values per acquisition group of a kind. The sample reads raw
 * events, so it is pinned to the actor snapshot the same way the other actor answers are.
 */
@Service
public class ActorSampleService {

	/** Property types a sample may read: the values must be numbers in the pack's schema. */
	private static final Set<String> NUMERIC_TYPES = Set.of("integer", "number");

	private final ActorKindService actorKindService;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final ActorAnswerCoverageResolver coverageResolver;
	private final ServerScopeResolver serverScopeResolver;

	public ActorSampleService(ActorKindService actorKindService, PackRegistry packRegistry, QueryRunner queryRunner,
		QueryProperties queryProperties, ActorAnswerCoverageResolver coverageResolver,
		ServerScopeResolver serverScopeResolver) {
		this.actorKindService = actorKindService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.coverageResolver = coverageResolver;
		this.serverScopeResolver = serverScopeResolver;
	}

	/**
	 * @return whether the request asks for a numeric sample
	 */
	public static boolean handles(QueryRequest request) {
		return request.sample() != null;
	}

	/**
	 * Computes a numeric sample for a project the caller may view.
	 *
	 * @param projectId the authorised project, from the access check; the only scope the query reads
	 * @param project   the project row, which gives its type and retention
	 * @param request   the query; {@code actor_kind} names the kind and {@code sample} the event, property and dimension
	 * @return the sample, with the snapshot's coverage
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the event, property or
	 *                      dimension is not one the pack and kind allow, or the window is too long; 400
	 *                      {@code unknown_actor_kind} when the project does not enable the kind; 503
	 *                      {@code query_unavailable} when ClickHouse cannot answer
	 */
	public QueryResponse query(UUID projectId, ProjectView project, QueryRequest request) {
		long startedAt = System.nanoTime();
		String kindName = ActorQueryService.requireActorKind(request);
		rejectOtherFields(request);
		ActorSampleRequest sample = request.sample();
		ActorRules rules = actorKindService.require(projectId, kindName);
		ProjectPack pack = packRegistry.require(project.getType());
		requireNumericProperty(pack, sample);
		requireAcquisitionDimension(rules, sample.acquisitionDimension());
		ActorWindow window = ActorQueryService.window(request);
		if (window.dayCount() > queryProperties.maxDistributionDays()) {
			throw QueryErrors.invalid("a sample may span at most " + queryProperties.maxDistributionDays()
				+ " days; narrow the window");
		}
		ActorPlan plan = ActorQueryCompiler.plan(projectId, pack, rules,
			new ActorRequest(List.of(ActorMetric.SESSIONS), null, ActorPartitions.select(this.serverScopeResolver, projectId,
				rules, request), window, List.of(), null, null),
			project.getRetentionDays(), queryProperties);

		ActorAnswerCoverageResolver.ActorAnswerCoverage answer = this.coverageResolver.resolve(projectId, project, kindName,
			window, plan);
		if (!answer.ready()) {
			return response(window, startedAt, answer.response(), emptySample(sample, answer.status()));
		}
		ActorScan scan = answer.scan();
		QuerySettings settings = ClickHouseQuerySettings.guardrails(this.queryProperties);
		ActorStatement statement = ActorSampleSql.statement(sample.eventName(), sample.property(),
			sample.acquisitionDimension(), queryProperties.maxGroups(), plan, scan, settings);
		QueryResult<ClickHouseRow> rows = this.queryRunner.run(statement);
		int groupKnown = rows.column("group_known");
		int groupValue = rows.column("group_value");
		int actors = rows.column("actors");
		int samples = rows.column("samples");
		int p50 = rows.column("p50");
		int p95 = rows.column("p95");
		int totalGroups = rows.column("total_groups");
		List<ActorSampleGroup> groups = new ArrayList<>(rows.size());
		for (ClickHouseRow row : rows) {
			String value = row.getLong(groupKnown) == 1 ? row.getString(groupValue) : null;
			groups.add(new ActorSampleGroup(value, row.getLong(actors), row.getLong(samples), row.getDouble(p50),
				row.getDouble(p95)));
		}
		boolean truncated = !rows.isEmpty() && rows.getFirst().getLong(totalGroups) > groups.size();
		return response(window, startedAt, answer.response(), new ActorSample("ok", sample.eventName(), sample.property(),
			sample.acquisitionDimension(), groups, truncated));
	}

	/**
	 * Rejects the fields a sample does not take. Only the kind, the window and the sample are read.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the first field a sample
	 *                      does not accept
	 */
	private static void rejectOtherFields(QueryRequest request) {
		boolean groupsOrFilters = (request.groupBy() != null && !request.groupBy().isEmpty())
			|| (request.filters() != null && !request.filters().isEmpty());
		boolean otherAnswers = request.distribution() != null || request.presence() != null
			|| request.cohortMatrix() != null || request.metrics() != null || request.inner() != null
			|| request.cohort() != null;
		boolean otherFields = request.aggregation() != null || request.eventName() != null || request.property() != null
			|| request.acquisitionValue() != null || request.horizonDays() != null;
		if (groupsOrFilters || otherAnswers || otherFields) {
			throw QueryErrors.invalid("sample takes no aggregation, filters, group_by or other actor field; it reads "
				+ "event_name, property and acquisition_dimension inside sample");
		}
	}

	/**
	 * Checks that the event is one of the pack's and that the property is a number in its schema.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the event or property is not
	 *                      a numeric property of an event the pack declares
	 */
	private static void requireNumericProperty(ProjectPack pack, ActorSampleRequest sample) {
		for (ProjectPack.EventDescriptor event : pack.events()) {
			if (!event.name().equals(sample.eventName())) {
				continue;
			}
			JsonNode schema = event.schema();
			JsonNode propertySchema = schema == null ? null : schema.path("properties").path(sample.property());
			if (propertySchema == null || !NUMERIC_TYPES.contains(propertySchema.path("type").asString())) {
				throw QueryErrors.invalid("sample.property must be a numeric property the event declares");
			}
			return;
		}
		throw QueryErrors.invalid("sample.event_name is not an event of this project type");
	}

	/**
	 * Checks that the kind declares the acquisition dimension.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the kind does not declare it
	 */
	private static void requireAcquisitionDimension(ActorRules rules, String dimension) {
		boolean declared = rules.acquisition().stream().anyMatch((acquisition) -> acquisition.key().equals(dimension));
		if (!declared) {
			throw QueryErrors.invalid("sample.acquisition_dimension is not declared by this actor kind");
		}
	}

	/**
	 * @return a sample with no groups, for a snapshot that cannot answer yet
	 */
	private static ActorSample emptySample(ActorSampleRequest sample, String status) {
		return new ActorSample(status, sample.eventName(), sample.property(), sample.acquisitionDimension(), List.of(), false);
	}

	/**
	 * Builds the response. The sample travels in its own field; the other answer fields stay empty.
	 */
	private static QueryResponse response(ActorWindow window, long startedAt, ActorCoverageResponse coverage,
		ActorSample sample) {
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()), UtcDays.startOfDay(window.lastDay().plusDays(1)),
			elapsedMs, null, null, null, null, null, null, null, null, null, coverage, null, null, null, null, sample, null, null);
	}
}
