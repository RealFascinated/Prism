package cc.fascinated.prism.analytics.game.minecraft.protocol.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A Minecraft game version and the protocol number clients report for it.
 *
 * @param protocol the protocol number, as a client reports it in a join
 * @param label    the game version as players know it, such as {@code 1.21 & 1.21.1} when releases share one number
 */
public record MinecraftProtocolVersionResponse(
	@JsonProperty("protocol") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int protocol,
	@JsonProperty("label") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String label) {
}
