package cc.fascinated.prism.analytics.query.config;

import cc.fascinated.prism.analytics.query.compiler.shared.model.QueryInterval;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Query limits and ClickHouse guardrails, bound from {@code prism.query}. They bound the work one request can ask
 * for, since there is no rate limiting yet.
 *
 * @param maxTimeRange             longest time range a query may cover
 * @param maxBuckets               most time buckets a query may produce
 * @param autoTargetPoints         points an {@code auto} interval aims for, like Grafana's {@code maxDataPoints}: the range divided by
 *                                 this, rounded to the nearest interval in {@code QueryInterval}, and bounded by
 *                                 {@code maxBuckets}
 * @param maxValueBuckets          most value columns a distribution (heatmap) query may ask for
 * @param maxGroups                most series a grouped query returns (the most frequent groups win)
 * @param maxGroupBy               most group-by fields in one query
 * @param maxFilters               most filters in one query
 * @param maxInValues              most values in one {@code in} filter
 * @param maxInnerRows             most rows the inner stage of a two-stage query may group; more fails the query
 * @param maxExecutionTime         ClickHouse {@code max_execution_time} for every query
 * @param maxMemoryUsage           ClickHouse {@code max_memory_usage} in bytes for every query
 * @param maxRowsToRead            ClickHouse {@code max_rows_to_read} for every query
 * @param suggestionWindow         how far back property value suggestions look
 * @param suggestionDefaultLimit   suggestions returned when the caller gives no limit
 * @param suggestionMaxLimit       most suggestions a caller may ask for
 * @param maxSuggestionPrefixLength longest accepted suggestion prefix in characters
 * @param slowThreshold            a query that takes longer than this is recorded in Prism's own metrics
 * @param slowMaxPerInterval       most slow queries recorded per metrics publish interval; the rest are only counted
 * @param maxRetainedLookback      longest history an actor query may scan back for first observations, which can reach
 *                                 past its display window up to the project's retention
 * @param maxCohortProbes          most join probes a cohort request may make: cohort days times horizon values
 * @param retainedScanBudget       longest span of retained history one presence query may scan; a longer scan answers
 *                                 {@code over_budget} instead of running
 * @param maxRetentionCells        most grid cells a retention matrix may cover: periods times offsets times split groups
 * @param maxDistributionDays      longest window, in UTC days, a session distribution may span
 */
@ConfigurationProperties("prism.query")
public record QueryProperties(
	@DefaultValue("400d") Duration maxTimeRange,
	@DefaultValue("2000") int maxBuckets,
	@DefaultValue("720") int autoTargetPoints,
	@DefaultValue("100") int maxValueBuckets,
	@DefaultValue("50") int maxGroups,
	@DefaultValue("3") int maxGroupBy,
	@DefaultValue("10") int maxFilters,
	@DefaultValue("100") int maxInValues,
	@DefaultValue("1000000") long maxInnerRows,
	@DefaultValue("10s") Duration maxExecutionTime,
	@DefaultValue("2147483648") long maxMemoryUsage,
	@DefaultValue("1000000000") long maxRowsToRead,
	@DefaultValue("7d") Duration suggestionWindow,
	@DefaultValue("50") int suggestionDefaultLimit,
	@DefaultValue("100") int suggestionMaxLimit,
	@DefaultValue("128") int maxSuggestionPrefixLength,
	@DefaultValue("500ms") Duration slowThreshold,
	@DefaultValue("20") int slowMaxPerInterval,
	@DefaultValue("1825d") Duration maxRetainedLookback,
	@DefaultValue("2700") int maxCohortProbes,
	@DefaultValue("1825d") Duration retainedScanBudget,
	@DefaultValue("250000") long maxRetentionCells,
	@DefaultValue("90") int maxDistributionDays) {
}
