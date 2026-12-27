package cc.fascinated.prism.analytics.game.minecraft.server.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Registers a server or refreshes its registration. Unknown fields are refused, so a project ID cannot be sent in the
 * body: the project comes from the key.
 *
 * @param name the name shown on pages, 1 to 64 printable characters
 * @param software the server software: {@code paper}, {@code folia}, {@code velocity} or {@code bungeecord}
 * @param pluginVersion the version of the Prism plugin running on the server
 * @param gameVersion the game version the server runs, required for backends
 * @param proxy the proxy this backend is reached through, or empty
 * @param instanceId the ID of the running process, or empty; it tells two installations sharing one server ID apart
 */
public record MinecraftServerRequest(
	@NotBlank @Size(max = 64) @Schema(example = "lobby-1") String name,
	@NotBlank @Size(max = 32) @Schema(example = "paper") String software,
	@JsonProperty("plugin_version") @NotBlank @Size(max = 64) String pluginVersion,
	@OptionalProperty @JsonProperty("game_version") @Size(max = 32) String gameVersion,
	@OptionalProperty @Valid ProxyLink proxy,
	@OptionalProperty @JsonProperty("instance_id")
	@Schema(description = "Random ID picked when the process starts, sent unchanged until it stops") UUID instanceId) {

	/**
	 * The proxy a backend is linked to and the name that proxy uses for the backend.
	 *
	 * @param id the proxy's server ID
	 * @param backend the backend name the proxy uses
	 */
	public record ProxyLink(@NotNull UUID id, @NotBlank @Size(max = 64) String backend) {
	}
}
