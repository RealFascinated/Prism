package cc.fascinated.prism.analytics.game.minecraft.server.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * The saved display order of a project's servers. Each ID is a server of the project and appears once; the list index is
 * the position.
 *
 * @param serverIds the server IDs in display order
 */
public record MinecraftServerOrderRequest(@JsonProperty("server_ids") @NotNull List<@NotNull UUID> serverIds) {
}
