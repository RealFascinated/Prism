package cc.fascinated.prism.platform.mcp.tool.dashboard;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.preview.PanelPreviewer;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.auth.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.auth.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.HashMap;
import java.util.Map;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class PreviewPanelTool {

	/** The range the tool description promises when the caller leaves time out. */
	private static final String DEFAULT_FROM = "now-24h";
	private static final String DEFAULT_TO = "now";

	private final PanelPreviewer previewer;
	private final JsonMapper jsonMapper;

	public PreviewPanelTool(PanelPreviewer previewer, JsonMapper jsonMapper) {
		this.previewer = previewer;
		this.jsonMapper = jsonMapper;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "preview_panel", description = """
		Runs a panel's query over a time range and summarises the result instead of returning raw data. Time \
		series and stat panels return seriesCount, points, min, max, avg and the first 10 series (group, \
		points, min, max, avg, last). Table and pie panels return columns and up to 20 rows with totalRows and \
		truncated; a pie row is one slice (the group and its value over the whole range). Heatmap panels \
		return interval, points (the cells that have observations) and min and max (the lowest and highest value \
		edge). \
		If the panel is invalid, problems lists each one with its guide topic and the query is not run. An empty \
		result adds hints: an event name never seen (with the closest names), a property not present on that \
		event, or an event not seen in the range. Give the panel as in a dashboard (type and query are required; \
		id, title and grid default). A filter value written as ${name} needs that name in variables.""")
	public String previewPanel(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "The panel: type and query, optionally id, title, grid and display") Map<String, Object> panel,
		@McpToolParam(description = "Range as {\"from\": \"now-24h\", \"to\": \"now\"}; units m, h, d, w or an RFC 3339 "
			+ "time. Default is the last 24 hours", required = false) Map<String, String> time,
		@McpToolParam(description = "Values for ${name} filter values, as {\"name\": value}", required = false) Map<String, Object> variables) {
		McpCall call = McpArguments.project(context, project);
		Map<String, String> range = new HashMap<>(Map.of("from", DEFAULT_FROM, "to", DEFAULT_TO));
		if (time != null) {
			range.putAll(time);
		}
		return McpJson.write(previewer.preview(call.userId(), call.projectId(), jsonMapper.valueToTree(panel),
			range, variables == null ? Map.of() : variables));
	}
}
