package cc.fascinated.prism.platform.plugin.controller;

import cc.fascinated.prism.platform.plugin.dto.PluginManifestResponse;
import cc.fascinated.prism.platform.plugin.service.PluginUpdateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Minecraft plugin manifest location. Public, so the download page can reach it before anyone signs in.
 */
@RestController
@RequestMapping("/api/v1/plugins/minecraft/update")
public class PluginUpdateController {

	private final PluginUpdateService pluginUpdateService;

	public PluginUpdateController(PluginUpdateService pluginUpdateService) {
		this.pluginUpdateService = pluginUpdateService;
	}

	/**
	 * Returns where the plugin manifest is published.
	 *
	 * @return the manifest URL
	 */
	@Operation(summary = "Get the Minecraft plugin manifest URL")
	@ApiResponse(responseCode = "200", description = "The absolute URL of the plugin manifest")
	@ApiResponse(responseCode = "404", description = "Plugin updates are not configured on this server")
	@GetMapping
	public PluginManifestResponse manifestUrl() {
		return pluginUpdateService.manifestUrl();
	}
}
