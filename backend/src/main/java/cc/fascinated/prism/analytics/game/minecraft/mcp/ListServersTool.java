package cc.fascinated.prism.analytics.game.minecraft.mcp;

import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerResponse;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.service.MinecraftServerService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.List;
import java.util.UUID;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Lists the registered servers of a Minecraft project so a dashboard author can select an exact server id.
 */
@Component
public class ListServersTool {

	private final MinecraftServerService serverService;

	public ListServersTool(MinecraftServerService serverService) {
		this.serverService = serverService;
	}

	/**
	 * Answers {@code list_servers} with the active servers of the project.
	 *
	 * @param context the MCP transport context, which carries the caller
	 * @param project the project id from {@code list_projects}
	 * @return the servers as a JSON array
	 */
	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_servers", description = """
		Lists the registered servers of a Minecraft project: name, id (a UUID), software and archived. Select a server \
		by its exact id, for example in a filter on the server label of a metric (see list_metric_labels). Only active \
		servers are returned, because points for an archived or deleted server are refused. A project that is not a Minecraft \
		project is an error. Returns a JSON array.""")
	public String listServers(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project) {
		McpCall call = McpArguments.project(context, project);
		List<ServerEntry> entries = serverService.list(call.userId(), call.projectId(), false).stream()
			.filter((server) -> server.deletionState() == MinecraftServerDeletionState.ACTIVE)
			.map(ListServersTool::entry).toList();
		return McpJson.write(entries);
	}

	/**
	 * Maps a registered server to the fields a dashboard author needs.
	 *
	 * @param server the server from the registry
	 * @return the entry
	 */
	private static ServerEntry entry(MinecraftServerResponse server) {
		return new ServerEntry(server.id(), server.name(), server.software(), server.archivedAt() != null);
	}

	/**
	 * A server as the tool reports it.
	 *
	 * @param id the server UUID
	 * @param name the name shown on pages
	 * @param software the server software
	 * @param archived whether the server is archived
	 */
	public record ServerEntry(UUID id, String name, String software, boolean archived) {
	}
}
