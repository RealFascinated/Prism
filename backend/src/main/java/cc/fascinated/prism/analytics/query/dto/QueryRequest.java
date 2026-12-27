package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QueryInterval;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QuerySource;
import cc.fascinated.prism.analytics.query.compiler.shared.model.RatePer;
import cc.fascinated.prism.analytics.query.dto.actor.ActorDistributionRequest;
import cc.fascinated.prism.analytics.query.dto.actor.ActorSampleRequest;
import cc.fascinated.prism.analytics.query.dto.actor.QueryAcquisitionValue;
import cc.fascinated.prism.analytics.query.dto.actor.QueryCohort;
import cc.fascinated.prism.analytics.query.dto.actor.QueryPresence;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrixRequest;
import cc.fascinated.prism.analytics.query.dto.segment.SegmentComparisonRequest;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * A structured query over one event name. Fields are plain strings so that every bad value is answered as
 * {@code invalid_query} with a short message. With {@code metrics} the query is a table query: one row per group
 * over the whole range, with no time buckets.
 *
 * @param eventName   the one event to query; leave out when an {@code event_name} filter picks the events
 * @param aggregation how each bucket is reduced
 * @param property    property to aggregate instead of the event value; for sum, avg, min, max, latest, earliest, unique and percentiles
 * @param groupBy     properties, {@code actor_id} or {@code event_name} to split the result by
 * @param filters     conditions every event must meet
 * @param interval    bucket width; defaults to {@code auto}
 * @param from        start of the range, RFC 3339; rounded down to a bucket boundary
 * @param to          end of the range, RFC 3339; rounded up to a bucket boundary
 * @param inner       first aggregation stage; {@code aggregation} then combines its results
 * @param metrics     named columns of a table query
 * @param orderBy     row order of a table query
 * @param limit       most rows a table query returns
 * @param cohort      only count events of actors with a matching event in the range
 * @param metric      the one metric to query when {@code source} is {@code metrics}
 * @param source      {@code events} (default), {@code usage} or {@code metrics}; a usage query reads the project's daily ingest counters
 * @param per         time unit of a {@code rate} aggregation: {@code 1s}, {@code 1m}, {@code 1h} or {@code 1d}
 * @param minInterval narrowest bucket width; {@code auto} is raised to it and a narrower {@code interval} is rejected
 * @param valueBuckets how many columns the value range of a histogram metric is split into; makes the query a distribution over time
 * @param actorKind   the kind of the actors that {@code actor_id} names; required wherever {@code actor_id} is used, and
 *                    limits the events read to that kind
 * @param stream      source {@code actors} only: the stream whose join and heartbeat events make an actor active
 * @param horizonDays source {@code actors} only: cohort horizons in days, from 1 to 365
 * @param acquisitionDimension source {@code actors} only: the first-touch dimension cohorts are grouped by
 * @param acquisitionValue source {@code actors} only: the one acquisition group to select
 * @param presence    source {@code actors} only: presence options, which replace the metrics
 * @param cohortMatrix source {@code actors} with aggregation {@code retention_curve} only: the retention matrix to compute
 * @param distribution source {@code actors} with no aggregation only: the distribution to compute
 * @param sample      source {@code actors} with no aggregation only: the numeric sample to compute; not allowed on dashboards
 * @param serverScope source {@code events} or {@code actors}: the Minecraft server whose events or players to count,
 *                    including the proxied joins that name it by its backend name
 * @param segment    source {@code actors} with a daily, cohort or observed metric only: the saved segment whose actors to count; not allowed on dashboards
 * @param segmentComparison source {@code actors} only: the baseline comparison to compute; not allowed on dashboards
 * @param previousPeriod also answer the period of the same length that ends where the range starts, in the response's {@code previous}
 * @param difference source {@code metrics} time series only: each bucket is replaced by its change from the bucket before
 *                   it, in the same unit, with the bucket before the range read as the first bucket's baseline
 */
public record QueryRequest(
	@OptionalProperty @JsonProperty("event_name") @Schema(description = "Exactly one of this and an `event_name` filter. Not allowed with source `metrics`.") String eventName,
	@OptionalProperty @JsonProperty("metric") @Schema(description = "Source `metrics` only, and required there: the metric name from list_metrics. Not allowed otherwise.") String metric,
	@OptionalProperty @JsonProperty("aggregation") @Schema(implementation = Aggregation.class, description = "How each bucket is reduced. Required unless `metrics` is used, which replaces it.") String aggregation,
	@OptionalProperty @JsonProperty("property") @Schema(description = "Property to aggregate instead of the event value. For sum, avg, min, max, latest, earliest, unique and percentiles. Not allowed with `inner`.") String property,
	@OptionalProperty @JsonProperty("group_by") @Schema(description = "Properties, `actor_id` or `event_name`, to split the result by.") List<String> groupBy,
	@OptionalProperty @JsonProperty("filters") List<QueryFilter> filters,
	@OptionalProperty @JsonProperty("interval") @Schema(implementation = QueryInterval.class, description = "Defaults to `auto`. With `metrics`, giving it makes the query a time series of every metric; leave it out for a table.") String interval,
	@JsonProperty("from") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time",
		description = "Rounded down to the interval. Used as is with `metrics`.") String from,
	@JsonProperty("to") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time",
		description = "Rounded up to the interval. Used as is with `metrics`.") String to,
	@OptionalProperty @JsonProperty("inner") @Schema(description = "Aggregates per inner group first; `aggregation` then combines those results. Allowed aggregations with inner: count, sum, avg, min, max, p50, p90, p95, p99.") QueryInner inner,
	@OptionalProperty @JsonProperty("metrics") @Schema(description = "1 to 8 named metrics. Without `interval`: a table with one row per `group_by` group over the whole range. With `interval`: a time series with one series per metric key and group, ranked by the first metric. Replaces `aggregation` and `property`; not allowed with `inner`.") List<QueryMetric> metrics,
	@OptionalProperty @JsonProperty("order_by") @Schema(description = "Table only. Defaults to the first metric, descending.") QueryOrder orderBy,
	@OptionalProperty @JsonProperty("limit") @Schema(description = "Table only: most rows to return, at most the group limit. Defaults to the group limit.") Integer limit,
	@OptionalProperty @JsonProperty("cohort") @Schema(description = "Only count events of actors that have a matching event in the range.") QueryCohort cohort,
	@OptionalProperty @JsonProperty("source") @Schema(implementation = QuerySource.class, description = "Defaults to `events`. `metrics` reads a counter, gauge or histogram named by `metric`: `aggregation` is `sum`, `rate`, `avg`, `min`, `max`, `latest`, `p50`, `p90`, `p95` or `p99` (which ones depend on the metric kind), `filters` and `group_by` name label keys, and `inner`, `cohort`, `property` and `event_name` are not allowed. `usage` reads the daily ingest counters: `aggregation` is `sum`, `property` or each metric's `property` is `events`, `raw_bytes`, `batches` or `rejected_events`, the interval is `1d` or `auto`, and `event_name`, `filters`, `group_by`, `inner`, `cohort`, `order_by` and `limit` are not allowed.") String source,
	@OptionalProperty @JsonProperty("per") @Schema(implementation = RatePer.class, description = "Required with `rate`, not allowed otherwise. With `metrics` each metric has its own.") String per,
	@OptionalProperty @JsonProperty("min_interval") @Schema(implementation = QueryInterval.class, description = "Narrowest bucket width. Not `auto`. Not allowed with a `metrics` table.") String minInterval,
	@OptionalProperty @JsonProperty("value_buckets") @Schema(description = "Source `metrics` with a histogram metric only: splits the observed value range into this many columns and returns how many observations fell in each column for each time bucket, instead of a reduced number. Replaces `aggregation`; not allowed with `group_by`, `metrics`, `per`, `order_by` or `limit`.") Integer valueBuckets,
	@OptionalProperty @JsonProperty("actor_kind") @Schema(maxLength = 32, pattern = "^[a-z][a-z0-9_]{0,31}$", description = "Kind of the actors that `actor_id` names, one the project has enabled. Required wherever `actor_id` is used in `group_by`, `property`, `filters`, `inner` or `cohort`; limits the events read to that kind. Not allowed with `usage` or `metrics`.") String actorKind,
	@OptionalProperty @JsonProperty("stream") @Schema(description = "Source `actors` only: the stream whose join and heartbeat events make an actor active. Must be a stream the kind declares.") String stream,
	@OptionalProperty @JsonProperty("horizon_days") @Schema(description = "Source `actors` only: cohort horizons in days, 1 to 365. Cohort metrics need at least one.") List<Integer> horizonDays,
	@OptionalProperty @JsonProperty("acquisition_dimension") @Schema(description = "Source `actors` only: groups cohorts by this first-touch dimension of the kind.") String acquisitionDimension,
	@OptionalProperty @JsonProperty("acquisition_value") @Schema(description = "Source `actors` only: restricts the cohorts to one acquisition group. Needs `acquisition_dimension`.") QueryAcquisitionValue acquisitionValue,
	@OptionalProperty @JsonProperty("presence") @Schema(description = "Source `actors` only: answers presence and reach measures instead of the actor metrics. Not allowed on dashboards.") QueryPresence presence,
	@OptionalProperty @JsonProperty("cohort_matrix") @Schema(description = "Source `actors` with aggregation `retention_curve` only: the retention matrix. Not allowed on dashboards.") CohortMatrixRequest cohortMatrix,
	@OptionalProperty @JsonProperty("distribution") @Schema(description = "Source `actors` with no aggregation only: the session distribution to compute. Not allowed on dashboards.") ActorDistributionRequest distribution,
	@OptionalProperty @JsonProperty("sample") @Schema(description = "Source `actors` with no aggregation only: a numeric event property sampled per acquisition group. Not allowed on dashboards.") ActorSampleRequest sample,
	@OptionalProperty @JsonProperty("server_scope") @Schema(format = "uuid", description = "Minecraft only. Source `events` or `actors`. Counts the events of this server: those it reported itself and those a proxy reported for a player routed to it by the backend name it is linked with. On `actors` a player counts once per day or session of the server. Must be a server of the project; a backend name shared by two servers counts for neither.") String serverScope,
	@OptionalProperty @JsonProperty("segment") @Schema(format = "uuid", description = "Source `actors` with a daily, cohort or observed metric only. Counts only the actors that match this saved segment of the project. Not allowed on dashboards.") String segment,
	@OptionalProperty @JsonProperty("segment_comparison") @Schema(description = "Source `actors` with no metric, aggregation or distribution only. Splits the baseline actors of one day by a split event on that day, and reads each group's return on the seventh day after and connected time over days one to seven. Not allowed on dashboards.") SegmentComparisonRequest segmentComparison,
	@OptionalProperty @JsonProperty("previous_period") @Schema(description = "Also answers the period of the same length that ends where `from` starts, in `previous`. Time series and tables without `group_by` or `cohort`; not with a metrics table, `value_buckets` or the `actors` source. Not allowed on dashboards.") Boolean previousPeriod,
	@OptionalProperty @JsonProperty("difference") @Schema(description = "Source `metrics` time series only: each bucket becomes its change from the bucket before it, in the same unit. The bucket before the range is read as the first bucket's baseline; a bucket without a baseline or value has no value. Not allowed with `metrics`, `previous_period`, `value_buckets` or `usage`.") Boolean difference) {
}
