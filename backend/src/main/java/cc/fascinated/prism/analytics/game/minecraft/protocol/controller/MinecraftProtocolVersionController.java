package cc.fascinated.prism.analytics.game.minecraft.protocol.controller;

import cc.fascinated.prism.analytics.game.minecraft.protocol.dto.MinecraftProtocolVersionResponse;
import cc.fascinated.prism.analytics.game.minecraft.protocol.service.MinecraftProtocolVersionService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Minecraft game versions Prism names from a client's protocol number. Clients report only the number; this list maps
 * it to the name players know.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/minecraft/protocol-versions")
public class MinecraftProtocolVersionController {

	private final MinecraftProtocolVersionService protocolVersionService;

	public MinecraftProtocolVersionController(MinecraftProtocolVersionService protocolVersionService) {
		this.protocolVersionService = protocolVersionService;
	}

	/**
	 * Lists the named versions, newest protocol first. A protocol number missing from the list has no name.
	 *
	 * @param currentUser the caller
	 * @param projectId   the project
	 * @return the named versions
	 */
	@Operation(summary = "List protocol versions")
	@ApiResponse(responseCode = "200", description = "The named versions, newest protocol first")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping
	public List<MinecraftProtocolVersionResponse> list(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId) {
		return protocolVersionService.list(currentUser.id(), projectId);
	}
}
