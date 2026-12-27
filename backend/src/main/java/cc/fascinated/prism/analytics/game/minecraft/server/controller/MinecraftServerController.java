package cc.fascinated.prism.analytics.game.minecraft.server.controller;

import cc.fascinated.prism.analytics.game.minecraft.server.dto.DeleteMinecraftServerRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerArchiveRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerOrderRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerRenameRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerResponse;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import cc.fascinated.prism.analytics.game.minecraft.server.service.MinecraftServerDeletionScheduler;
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
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servers of a Minecraft project as its members see them. Reads need view access; changes need
 * settings access and a live project.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/minecraft/servers")
public class MinecraftServerController {

	private final MinecraftServerService serverService;
	private final MinecraftServerDeletionScheduler deletionScheduler;

	public MinecraftServerController(MinecraftServerService serverService,
		MinecraftServerDeletionScheduler deletionScheduler) {
		this.serverService = serverService;
		this.deletionScheduler = deletionScheduler;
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

	@Operation(summary = "Rename a server", description = "The new name takes precedence over the plugin configuration.")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PostMapping("/{serverId}/rename")
	public MinecraftServerResponse rename(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID serverId, @Valid @RequestBody MinecraftServerRenameRequest request) {
		return serverService.rename(currentUser.id(), projectId, serverId, request.expectedRevision(), request.name());
	}

	/**
	 * Saves the display order of the project's servers. The list index of each server ID becomes its position.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param request the server IDs in display order
	 */
	@Operation(summary = "Reorder servers")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@CsrfHeader
	@PutMapping("/order")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void reorder(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody MinecraftServerOrderRequest request) {
		serverService.reorder(currentUser.id(), projectId, request.serverIds());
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

	/**
	 * Deletes a server's events and server metrics. The server stops accepting data at once and its ID stays refused; the
	 * removal runs in the background, and reading the server shows its progress.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param request the name and revision read
	 * @return the server with its deletion progress
	 */
	@Operation(summary = "Delete a server's data")
	@ApiResponse(responseCode = "202", description = "The deletion is queued or running")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PostMapping("/{serverId}/deletion")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public MinecraftServerResponse requestDeletion(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId, @PathVariable UUID serverId,
		@Valid @RequestBody DeleteMinecraftServerRequest request) {
		MinecraftServerRow deletion = serverService.requestDeletion(currentUser.id(), projectId, serverId, request);
		deletionScheduler.schedule(projectId, serverId, deletion.getDeletionJobId(), deletion.getDeletionRequestedAt());
		return MinecraftServerResponse.of(deletion);
	}
}
