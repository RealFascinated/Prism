package cc.fascinated.prism.platform.mcp.dto.dashboard;

import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.QueryColumn;
import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.platform.mcp.dto.McpProblem;
import java.time.Instant;
import java.util.List;

/**
 * What a panel's query returns, summarised. Time-series fields and table fields are never both set. {@code value} is
 * the number a stat panel shows. {@code coverage} is set for the {@code actors} source only.
 */
public record McpPanelPreview(Instant from, Instant to, @OptionalProperty String interval, @OptionalProperty Integer seriesCount, @OptionalProperty Integer points,
	@OptionalProperty Double min, @OptionalProperty Double max, @OptionalProperty Double avg, @OptionalProperty Double value, @OptionalProperty List<McpSeriesSummary> series, @OptionalProperty List<QueryColumn> columns,
	@OptionalProperty List<List<Object>> rows, @OptionalProperty Long totalRows, @OptionalProperty Boolean truncated, Boolean empty, List<McpProblem> problems,
	List<String> hints, @OptionalProperty ActorCoverageResponse coverage) {
}
