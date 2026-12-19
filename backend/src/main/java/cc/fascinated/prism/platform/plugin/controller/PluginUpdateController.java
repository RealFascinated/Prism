package cc.fascinated.prism.platform.plugin.controller;

import cc.fascinated.prism.platform.plugin.dto.PluginUpdateResponse;
import cc.fascinated.prism.platform.plugin.service.PluginUpdateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Minecraft plugin builds. Public, so the download page can reach them before anyone signs in.
 */
@RestController
@RequestMapping("/api/v1/plugins/minecraft/update")
public class PluginUpdateController {

	private final PluginUpdateService pluginUpdateService;

	public PluginUpdateController(PluginUpdateService pluginUpdateService) {
		this.pluginUpdateService = pluginUpdateService;
	}

	/**
	 * Returns the current plugin version and, per platform, the jar's download URL, checksum, size and signature.
	 *
	 * @return the current plugin builds
	 */
	@Operation(summary = "Get the current Minecraft plugin builds")
	@ApiResponse(responseCode = "200", description = "The current version and, for each platform, its download URL, checksum, size and signature")
	@ApiResponse(responseCode = "404", description = "Plugin updates are not configured on this server")
	@ApiResponse(responseCode = "502", description = "The plugin manifest could not be read from storage")
	@GetMapping
	public PluginUpdateResponse minecraftUpdate() {
		return pluginUpdateService.minecraftUpdate();
	}
}
