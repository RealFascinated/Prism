package cc.fascinated.prism.analytics.game.minecraft.domain.model;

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
 * A row of {@code minecraft_domains}: one host of the project's join domain list, with its display label. Joins from a
 * listed host are recorded; the host may be changed, which only affects events ingested after the change.
 */
@Entity
@Table(name = "minecraft_domains")
@Getter
@NoArgsConstructor
public class MinecraftDomainRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "project_id", nullable = false)
	private UUID projectId;

	@Column(name = "revision", nullable = false)
	private long revision;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Column(name = "host", nullable = false)
	private String host;

	@Column(name = "display_name")
	private String displayName;

	@Column(name = "notes")
	private String notes;

	/**
	 * Creates a row at its first revision.
	 *
	 * @param projectId the project the host belongs to
	 * @param host the normalised host
	 * @param displayName the label, or {@code null} to show the host
	 * @param notes free text, or {@code null}
	 * @param updatedAt the server time of the write
	 */
	public MinecraftDomainRow(UUID projectId, String host, String displayName, String notes, Instant updatedAt) {
		this.projectId = projectId;
		this.host = host;
		this.displayName = displayName;
		this.notes = notes;
		this.updatedAt = updatedAt;
		this.revision = 1;
	}
}
