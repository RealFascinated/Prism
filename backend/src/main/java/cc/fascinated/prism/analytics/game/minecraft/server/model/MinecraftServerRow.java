package cc.fascinated.prism.analytics.game.minecraft.server.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code minecraft_servers}. The proxy link is the proxy's ID and the backend name it uses for this server; both are
 * set together or not at all. The deletion columns hold the job's progress and the tombstone.
 */
@Entity
@Table(name = "minecraft_servers")
@Getter
@NoArgsConstructor
public class MinecraftServerRow {

	@EmbeddedId
	private MinecraftServerId id;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "position", nullable = false)
	private int position;

	@Column(name = "software", nullable = false)
	private String software;

	@Column(name = "plugin_version", nullable = false)
	private String pluginVersion;

	@Column(name = "game_version")
	private String gameVersion;

	@Column(name = "first_seen", nullable = false)
	private Instant firstSeen;

	@Column(name = "last_seen", nullable = false)
	private Instant lastSeen;

	@Column(name = "archived_at")
	private Instant archivedAt;

	@Column(name = "revision", nullable = false)
	private long revision;

	@Column(name = "proxy_id")
	private UUID proxyId;

	@Column(name = "proxy_backend")
	private String proxyBackend;

	@Enumerated(EnumType.STRING)
	@Column(name = "deletion_state", nullable = false)
	private MinecraftServerDeletionState deletionState;

	@Enumerated(EnumType.STRING)
	@Column(name = "deletion_stage")
	private MinecraftServerDeletionStage deletionStage;

	@Column(name = "deletion_requested_at")
	private Instant deletionRequestedAt;

	@Column(name = "completed_units", nullable = false)
	private int completedUnits;

	@Column(name = "total_units", nullable = false)
	private int totalUnits;

	@Column(name = "last_error_code")
	private String lastErrorCode;

	@Column(name = "deletion_job_id")
	private UUID deletionJobId;

	public boolean isActive() {
		return deletionState == MinecraftServerDeletionState.ACTIVE && archivedAt == null;
	}

	@Column(name = "deleted_at")
	private Instant deletedAt;
}
