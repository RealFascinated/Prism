package cc.fascinated.prism.platform.mcp.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/**
 * The shape of one series in a preview.
 *
 * @param metric the metric key the series plots; only present when the query has {@code metrics}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpSeriesSummary(String metric, Map<String, String> group, int points, Double min, Double max, Double avg,
	Double last) {
}
