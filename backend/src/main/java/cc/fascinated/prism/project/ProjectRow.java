package cc.fascinated.prism.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code projects}. The id is database-generated ({@code uuidv7()}) and the schema is owned by Flyway, so
 * Hibernate only validates this mapping against it.
 */
@Entity
@Table(name = "projects")
@Getter
@NoArgsConstructor
public class ProjectRow {

	@Id
	private UUID id;

	@Column(name = "org_id", nullable = false)
	private UUID orgId;

	@Column(nullable = false)
	private String slug;

	@Column(nullable = false)
	private String name;

	@Column(name = "retention_days", nullable = false)
	private int retentionDays;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	/** Set when the project is archived: ingest is refused and its API keys stop working. */
	@Column(name = "archived_at")
	private Instant archivedAt;

	public boolean isArchived() {
		return archivedAt != null;
	}
}
