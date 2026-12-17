package cc.fascinated.prism.analytics.game.minecraft.server.controller;

import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerArchiveRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerResponse;
import cc.fascinated.prism.analytics.game.minecraft.server.service.MinecraftServerService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servers of a Minecraft project as its members see them. Reads need view access; archiving and restoring need settings
 * access and a live project.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/minecraft/servers")
public class MinecraftServerController {

	private final MinecraftServerService serverService;

	public MinecraftServerController(MinecraftServerService serverService) {
		this.serverService = serverService;
	}

	/**
	 * Lists the project's servers in name order.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param archived {@code true} to list the archived servers instead of the active ones
	 * @return the servers
	 */
	@Operation(summary = "List servers")
	@ApiResponse(responseCode = "200", description = "The servers, in name order")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping
	public List<MinecraftServerResponse> list(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@RequestParam(defaultValue = "false") boolean archived) {
		return serverService.list(currentUser.id(), projectId, archived);
	}

	/**
	 * Lists the proxy backend names that players were routed to but that no registered server resolves to.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @return the backend names, in order
	 */
	@Operation(summary = "List unlinked proxy backends")
	@ApiResponse(responseCode = "200", description = "The backend names the proxy reported that no server links to")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping("/unlinked")
	public List<String> listUnlinked(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return serverService.listUnlinkedProxyBackends(currentUser.id(), projectId);
	}

	/**
	 * Reads one server, archived or not.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @return the server
	 */
	@Operation(summary = "Get a server")
	@ApiResponse(responseCode = "200", description = "The server")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping("/{serverId}")
	public MinecraftServerResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID serverId) {
		return serverService.get(currentUser.id(), projectId, serverId);
	}

	/**
	 * Archives a server. It leaves the active list and stops accepting registrations; its history stays.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param request the revision read
	 * @return the archived server
	 */
	@Operation(summary = "Archive a server")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PostMapping("/{serverId}/archive")
	public MinecraftServerResponse archive(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID serverId, @Valid @RequestBody MinecraftServerArchiveRequest request) {
		return serverService.archive(currentUser.id(), projectId, serverId, request.expectedRevision());
	}

	/**
	 * Restores an archived server.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param request the revision read
	 * @return the restored server
	 */
	@Operation(summary = "Restore a server")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PostMapping("/{serverId}/restore")
	public MinecraftServerResponse restore(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID serverId, @Valid @RequestBody MinecraftServerArchiveRequest request) {
		return serverService.restore(currentUser.id(), projectId, serverId, request.expectedRevision());
	}
}
