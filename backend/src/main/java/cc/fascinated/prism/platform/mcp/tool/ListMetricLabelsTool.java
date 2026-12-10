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
 * Lists the label keys of a metric, for choosing group by and filter keys.
 */
@Component
public class ListMetricLabelsTool {

	private final MetricCatalogService catalogService;

	public ListMetricLabelsTool(MetricCatalogService catalogService) {
		this.catalogService = catalogService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_metric_labels", description = """
		Lists the label keys a metric has, with how many distinct values and series each key has, plus the metric's \
		kind and series count. Use it to pick group_by and filter keys; keys you have not seen here do not exist \
		on the metric. Returns the metric summary and its keys.""")
	public String listMetricLabels(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Metric name from list_metrics") String metric) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(catalogService.listLabels(call.userId(), call.projectId(), metric));
	}
}
