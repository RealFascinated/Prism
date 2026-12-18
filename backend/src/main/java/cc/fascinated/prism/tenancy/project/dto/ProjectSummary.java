package cc.fascinated.prism.tenancy.project.dto;

import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Instant;
import java.util.UUID;

/**
 * A read-only copy of a project's columns, returned by access checks so a request never loads the entity.
 */
public record ProjectSummary(UUID id, UUID orgId, String slug, String name, String type, int retentionDays,
	Instant createdAt, Instant archivedAt, Instant iconUpdatedAt) implements ProjectView {

	@Override
	public UUID getId() {
		return this.id;
	}

	@Override
	public UUID getOrgId() {
		return this.orgId;
	}

	@Override
	public String getSlug() {
		return this.slug;
	}

	@Override
	public String getName() {
		return this.name;
	}

	@Override
	public String getType() {
		return this.type;
	}

	@Override
	public int getRetentionDays() {
		return this.retentionDays;
	}

	@Override
	public Instant getCreatedAt() {
		return this.createdAt;
	}

	@Override
	public Instant getArchivedAt() {
		return this.archivedAt;
	}

	@Override
	public Instant getIconUpdatedAt() {
		return this.iconUpdatedAt;
	}

	@Override
	public boolean isArchived() {
		return this.archivedAt != null;
	}
}
