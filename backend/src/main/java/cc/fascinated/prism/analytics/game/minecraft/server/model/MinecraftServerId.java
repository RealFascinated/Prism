package cc.fascinated.prism.analytics.game.minecraft.server.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

@Embeddable
public record MinecraftServerId(
	@Column(name = "project_id") UUID projectId,
	@Column(name = "id") UUID id) implements Serializable {
}
