package cc.fascinated.prism.analytics.query.dto;

import lombok.Builder;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QueryInterval;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.actor.ActorDistribution;
import cc.fascinated.prism.analytics.query.dto.actor.ActorSample;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrix;
import cc.fascinated.prism.analytics.query.dto.retention.ReturnInterval;
import cc.fascinated.prism.analytics.query.dto.segment.SegmentComparison;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * Query result. A query without {@code metrics} answers with aligned time series (every series has one value per
 * timestamp); a table query answers with columns and rows. Fields of the other shape are left out.
 *
 * @param from        start of the range (of the first bucket for a time series)
 * @param to          end of the range, exclusive (of the last bucket for a time series)
 * @param elapsedMs   how long the database took to answer
 * @param interval    time series only: the bucket width used, which is never {@code auto}
 * @param timestamps  time series only: start of every bucket, epoch seconds
 * @param series      time series only: one series without group by, otherwise one per group (the groups with the highest values of the metric when there are more than the limit); with {@code metrics}, one per metric key and group, ranked by the first metric
 * @param columns     table only: the group columns, in {@code group_by} order, then the metrics, in request order
 * @param rows        table only: one array per row, with one entry per column in the same order
 * @param totalRows   table: how many rows there were before {@code limit}; grouped time series: how many groups there were
 * @param valueBounds distribution only: the edges of the value columns, ascending; column {@code i} covers {@code (valueBounds[i], valueBounds[i+1]]}
 * @param cells       distribution only: the non-empty cells as {@code [time index, value column, observations]}, ordered by time then column
 * @param truncated   table: whether {@code limit} cut rows off; grouped time series: whether groups were left out
 * @param coverage    {@code actors} source only: what the actor data behind the answer covers
 * @param presence    presence answers only: the measure's values
 * @param cohortMatrix retention matrix answers only: the matrix
 * @param returnInterval average return interval answers only: the interval
 * @param distribution session distribution answers only: the buckets or grid, with the counts behind them
 * @param sample       numeric sample answers only: the groups with their counts and percentiles
 * @param segmentComparison segment comparison answers only: the groups with their returns and mean connected time
 * @param previous    only when the request set {@code previous_period}: the period before the range
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QueryResponse(
	@JsonProperty("from") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant from,
	@JsonProperty("to") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant to,
	@JsonProperty("elapsed_ms") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Milliseconds the database took to answer.") long elapsedMs,
	@OptionalProperty @JsonProperty("interval") @Schema(implementation = QueryInterval.class, description = "Time series only.") String interval,
	@OptionalProperty @JsonProperty("timestamps") @Schema(description = "Time series only: start of every bucket, epoch seconds.") List<Long> timestamps,
	@OptionalProperty @JsonProperty("series") @Schema(description = "Time series only. With `metrics`, one series per metric key and group.") List<QuerySeries> series,
	@OptionalProperty @JsonProperty("columns") @Schema(description = "Table only: the group columns, then the metrics.") List<QueryColumn> columns,
	@OptionalProperty @JsonProperty("rows") @Schema(description = "Table only: one array per row, one entry per column. Group entries are strings, metric entries are numbers or null.") List<List<Object>> rows,
	@OptionalProperty @JsonProperty("total_rows") @Schema(description = "Table: rows before `limit`. Grouped time series: number of groups before the cap.") Long totalRows,
	@OptionalProperty @JsonProperty("truncated") @Schema(description = "Table: whether `limit` cut rows off. Grouped time series: whether groups were left out.") Boolean truncated,
	@OptionalProperty @JsonProperty("value_bounds") @Schema(description = "Distribution only: the edges of the value columns, ascending. Column `i` covers values above `value_bounds[i]` up to `value_bounds[i+1]`. Empty when there were no observations; observations not above zero are in the first column.") List<Double> valueBounds,
	@OptionalProperty @JsonProperty("cells") @Schema(description = "Distribution only: the non-empty cells as `[time index, value column, observations]`, where the time index points into `timestamps`.") List<List<Long>> cells,
	@OptionalProperty @JsonProperty("coverage") @Schema(description = "`actors` source only: what the actor data behind the answer covers. Null values mean unavailable, never zero.") ActorCoverageResponse coverage,
	@OptionalProperty @JsonProperty("presence") @Schema(description = "Presence answers only: the measure's values, with the snapshot they were read from.") PresenceResult presence,
	@OptionalProperty @JsonProperty("cohort_matrix") @Schema(description = "Retention matrix answers only.") CohortMatrix cohortMatrix,
	@OptionalProperty @JsonProperty("return_interval") @Schema(description = "Average return interval answers only.") ReturnInterval returnInterval,
	@OptionalProperty @JsonProperty("distribution") @Schema(description = "Session distribution answers only.") ActorDistribution distribution,
	@OptionalProperty @JsonProperty("sample") @Schema(description = "Numeric sample answers only.") ActorSample sample,
	@OptionalProperty @JsonProperty("segment_comparison") @Schema(description = "Segment comparison answers only.") SegmentComparison segmentComparison,
	@OptionalProperty @JsonProperty("previous") @Schema(description = "Only with `previous_period`: the period of the same length before the range.") QueryPreviousPeriod previous) {

	/**
	 * Starts the response of an actor answer over a window; the caller adds the fields of its answer.
	 *
	 * @param from      start of the range
	 * @param to        end of the range, exclusive
	 * @param elapsedMs how long the database took to answer
	 * @param coverage  what the actor data behind the answer covers
	 * @return the builder
	 */
	public static QueryResponseBuilder forWindow(Instant from, Instant to, long elapsedMs, ActorCoverageResponse coverage) {
		return builder().from(from).to(to).elapsedMs(elapsedMs).coverage(coverage);
	}

	/**
	 * Builds the response of a presence query, which carries its values in {@code presence} and no series or table.
	 *
	 * @param from      start of the requested range
	 * @param to        end of the requested range
	 * @param elapsedMs how long the database took to answer
	 * @param presence  the presence answer
	 * @return the response
	 */
	public static QueryResponse ofPresence(Instant from, Instant to, long elapsedMs, PresenceResult presence) {
		return new QueryResponse(from, to, elapsedMs, null, null, null, null, null, null, null, null, null, null,
			presence, null, null, null, null, null, null);
	}
}
