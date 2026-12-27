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
import java.util.Map;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
public class ListMetricSeriesTool {

	private final MetricCatalogService catalogService;
	private final RegistryProperties registryProperties;

	public ListMetricSeriesTool(MetricCatalogService catalogService, RegistryProperties registryProperties) {
		this.catalogService = catalogService;
		this.registryProperties = registryProperties;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_metric_series", description = """
		Lists the series of a metric: each label combination with its kind and when it was first and last seen. Use \
		it to check which label combinations exist, or to find what a label filter will match. labels narrows the \
		list to series that have all the given label values. Returns items and nextCursor (pass it as cursor for the \
		next page).""")
	public String listMetricSeries(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Metric name from list_metrics") String metric,
		@McpToolParam(description = "Only series with all of these label values, like {\"route\":\"/api\"}", required = false) Map<String, String> labels,
		@McpToolParam(description = "Series per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(McpPaging.slice(
			catalogService.listSeries(call.userId(), call.projectId(), metric, labels, registryProperties.maxLimit()),
			limit, cursor));
	}
}
