package cc.fascinated.prism.platform.mcp.tool.discovery;

import cc.fascinated.prism.analytics.metrics.service.MetricCatalogService;
import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.auth.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.McpPaging;
import cc.fascinated.prism.platform.mcp.auth.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
public class ListLabelValuesTool {

	private final MetricCatalogService catalogService;
	private final RegistryProperties registryProperties;

	public ListLabelValuesTool(MetricCatalogService catalogService, RegistryProperties registryProperties) {
		this.catalogService = catalogService;
		this.registryProperties = registryProperties;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_label_values", description = """
		Lists the values of one label of a metric, each with how many series have it, the most series first. Use it \
		to pick filter values and variable defaults instead of guessing. key is a label key from list_metric_labels. \
		Returns items and nextCursor (pass it as cursor for the next page).""")
	public String listLabelValues(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Metric name from list_metrics") String metric,
		@McpToolParam(description = "Label key from list_metric_labels") String key,
		@McpToolParam(description = "Only values starting with this text, ignoring case", required = false) String prefix,
		@McpToolParam(description = "Values per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(McpPaging.slice(
			catalogService.listLabelValues(call.userId(), call.projectId(), metric, key, prefix,
				registryProperties.maxLimit()), limit, cursor));
	}
}
