package cc.fascinated.prism.platform.mcp.dto;

import cc.fascinated.prism.analytics.query.dto.QueryColumn;
import java.time.Instant;
import java.util.List;

/**
 * What a panel's query returns, summarised. Time-series fields and table fields are never both set. {@code value} is
 * the number a stat panel shows.
 */
public record McpPanelPreview(Instant from, Instant to, String interval, Integer seriesCount, Integer points,
	Double min, Double max, Double avg, Double value, List<McpSeriesSummary> series, List<QueryColumn> columns,
	List<List<Object>> rows, Long totalRows, Boolean truncated, Boolean empty, List<McpProblem> problems,
	List<String> hints) {
}
