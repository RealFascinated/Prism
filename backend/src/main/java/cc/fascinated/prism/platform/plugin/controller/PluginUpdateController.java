package cc.fascinated.prism.platform.plugin.controller;

import cc.fascinated.prism.platform.plugin.dto.PluginUpdateResponse;
import cc.fascinated.prism.platform.plugin.service.PluginUpdateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Minecraft plugin update locations. Public, so the download page can reach them before anyone signs in.
 */
@RestController
@RequestMapping("/api/v1/plugins/minecraft/update")
public class PluginUpdateController {

	private final PluginUpdateService pluginUpdateService;

	public PluginUpdateController(PluginUpdateService pluginUpdateService) {
		this.pluginUpdateService = pluginUpdateService;
	}

	/**
	 * Returns the full URLs of the plugin manifest and its signature.
	 *
	 * @return the manifest and signature URLs
	 */
	@Operation(summary = "Get the Minecraft plugin manifest and signature URLs")
	@ApiResponse(responseCode = "200", description = "Absolute URLs of the signed plugin manifest and its detached signature")
	@ApiResponse(responseCode = "404", description = "Plugin updates are not configured on this server")
	@GetMapping
	public PluginUpdateResponse minecraftUpdate() {
		return pluginUpdateService.minecraftUpdate();
	}
}
