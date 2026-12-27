package cc.fascinated.prism.tenancy.project.dto.lookup;

import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Instant;
import java.util.UUID;
import lombok.Value;

/**
 * A read-only copy of a project's columns, returned by access checks so a request never loads the entity.
 */
@Value
public class ProjectSummary implements ProjectView {

	UUID id;
	UUID orgId;
	String slug;
	String name;
	String type;
	int retentionDays;
	Instant createdAt;
	Instant archivedAt;
	Instant iconUpdatedAt;

	@Override
	public boolean isArchived() {
		return this.archivedAt != null;
	}
}
