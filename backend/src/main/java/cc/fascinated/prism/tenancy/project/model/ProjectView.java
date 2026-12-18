package cc.fascinated.prism.tenancy.project.model;

import java.time.Instant;
import java.util.UUID;

/**
 * The read-only project fields shared by the {@link ProjectRow} entity and the ProjectSummary projection, so a read
 * path can work with either without loading the entity.
 */
public interface ProjectView {

	UUID getId();

	UUID getOrgId();

	String getSlug();

	String getName();

	String getType();

	int getRetentionDays();

	Instant getCreatedAt();

	Instant getArchivedAt();

	Instant getIconUpdatedAt();

	boolean isArchived();
}
