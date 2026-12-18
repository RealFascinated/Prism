package cc.fascinated.prism.tenancy.project.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.UuidGenerator;

/**
 * A row of {@code projects}. The id is generated as a UUIDv7 by Hibernate, and the schema is owned by Flyway, so
 * Hibernate only validates this mapping against it. A project whose deletion was requested is invisible to every
 * query on this entity, so it behaves as not found everywhere until the background task removes the row.
 */
@Entity
@SQLRestriction("deletion_requested_at IS NULL")
@Table(name = "projects")
@Getter
@NoArgsConstructor
public class ProjectRow implements ProjectView {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "org_id", nullable = false)
	private UUID orgId;

	@Column(nullable = false)
	private String slug;

	@Column(nullable = false)
	private String name;

	/** The project type slug; decides the pack of pages, presets and event descriptors the project shows. */
	@Column(nullable = false)
	private String type;

	@Column(name = "retention_days", nullable = false)
	private int retentionDays;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	/** Set when the project is archived: ingest is refused and its API keys stop working. */
	@Column(name = "archived_at")
	private Instant archivedAt;

	/** Set when the project has an icon in object storage; changes with every upload, so it doubles as the version. */
	@Column(name = "icon_updated_at")
	private Instant iconUpdatedAt;

	/** Set when deletion was requested; the row is hidden from all entity queries from then on. */
	@Column(name = "deletion_requested_at")
	private Instant deletionRequestedAt;

	@Column(name = "registry_completed_through", insertable = false, updatable = false)
	private Instant registryCompletedThrough;

	public ProjectRow(UUID orgId, String slug, String name, String type, int retentionDays, Instant now) {
		this.orgId = orgId;
		this.slug = slug;
		this.name = name;
		this.type = type;
		this.retentionDays = retentionDays;
		this.createdAt = now;
	}

	public boolean isArchived() {
		return archivedAt != null;
	}

	public void rename(String name) {
		this.name = name;
	}

	public void changeSlug(String slug) {
		this.slug = slug;
	}

	public void changeRetentionDays(int retentionDays) {
		this.retentionDays = retentionDays;
	}

	public void archive(Instant now) {
		this.archivedAt = now;
	}

	public void unarchive() {
		this.archivedAt = null;
	}

	public void changeIcon(Instant now) {
		this.iconUpdatedAt = now;
	}

	public void requestDeletion(Instant now) {
		this.deletionRequestedAt = now;
	}
}
