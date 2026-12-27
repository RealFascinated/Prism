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
public class ListMetricsTool {

	private final MetricCatalogService catalogService;
	private final RegistryProperties registryProperties;

	public ListMetricsTool(MetricCatalogService catalogService, RegistryProperties registryProperties) {
		this.catalogService = catalogService;
		this.registryProperties = registryProperties;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_metrics", description = """
		Lists the metrics seen in a project in alphabetical order: name, kind (counter, gauge or histogram), how many \
		series each has, whether it is overflowing (new label combinations were folded into the __overflow__ series), \
		and when it was first and last seen. Run this before writing a metrics query: metric must be one of these, \
		never a guess. Returns items and nextCursor (pass it as cursor for the next page).""")
	public String listMetrics(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Only names starting with this text, ignoring case", required = false) String prefix,
		@McpToolParam(description = "Metrics per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(McpPaging.slice(
			catalogService.listMetrics(call.userId(), call.projectId(), prefix, registryProperties.maxLimit()),
			limit, cursor));
	}
}
