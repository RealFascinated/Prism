package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.metrics.service.MetricCatalogService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Shows how close a project is to its series limits and which metrics are overflowing.
 */
@Component
public class GetMetricCardinalityTool {

	private final MetricCatalogService catalogService;

	public GetMetricCardinalityTool(MetricCatalogService catalogService) {
		this.catalogService = catalogService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "get_metric_cardinality", description = """
		Shows how many metric series the project has against the per-project and per-metric limits, and the metrics \
		with the most series. A metric with overflowSince set had new label combinations folded into its \
		__overflow__ series since then: its totals stay right, but those series cannot be told apart. Use it to find \
		labels with too many values (ids, urls, timestamps) that should not be labels.""")
	public String getMetricCardinality(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Metrics in the top list, 1 to 50, default 20", required = false) Integer limit) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(catalogService.cardinality(call.userId(), call.projectId(), limit));
	}
}
