package cc.fascinated.prism.platform.mcp.dto.dashboard;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/**
 * The shape of one series in a preview.
 *
 * @param metric the metric key the series plots; only present when the query has {@code metrics}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpSeriesSummary(@OptionalProperty String metric, @OptionalProperty Map<String, String> group, int points, @OptionalProperty Double min, @OptionalProperty Double max, @OptionalProperty Double avg,
	@OptionalProperty Double last) {
}
