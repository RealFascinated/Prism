package cc.fascinated.prism.analytics.game.minecraft.vote.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code minecraft_vote_sites}. The site name is the key votes arrive with and cannot change; the reporter is the
 * server whose vote plugin forwards the site's votes, and it is {@code null} once that server is deleted.
 */
@Entity
@Table(name = "minecraft_vote_sites")
@Getter
@NoArgsConstructor
public class MinecraftVoteSiteRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "project_id", nullable = false)
	private UUID projectId;

	@Column(name = "revision", nullable = false)
	private long revision;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Column(name = "site", nullable = false)
	private String site;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "enabled", nullable = false)
	private boolean enabled;

	@Column(name = "reporter_id")
	private UUID reporterId;

	@Column(name = "removed_at")
	private Instant removedAt;

	/**
	 * Creates a row at its first revision.
	 *
	 * @param projectId the project the site belongs to
	 * @param site the site name votes arrive with
	 * @param name the label shown for the site
	 * @param reporterId the server that forwards the site's votes
	 * @param enabled whether the site's votes are accepted
	 * @param updatedAt the server time of the write
	 */
	public MinecraftVoteSiteRow(UUID projectId, String site, String name, UUID reporterId, boolean enabled,
		Instant updatedAt) {
		this.projectId = projectId;
		this.site = site;
		this.name = name;
		this.reporterId = reporterId;
		this.enabled = enabled;
		this.updatedAt = updatedAt;
		this.revision = 1;
	}
}
