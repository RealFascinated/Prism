package cc.fascinated.prism.tenancy.project.model;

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
 * A row of {@code project_members}: one org member's role in one project. The org id is stored alongside so the
 * database can enforce that the user belongs to the project's org.
 */
@Entity
@Table(name = "project_members")
@Getter
@NoArgsConstructor
public class ProjectMemberRow {

	@EmbeddedId
	private ProjectMemberId id;

	@Column(name = "org_id", nullable = false)
	private UUID orgId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ProjectRole role;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	public ProjectMemberRow(ProjectMemberId id, UUID orgId, ProjectRole role, Instant now) {
		this.id = id;
		this.orgId = orgId;
		this.role = role;
		this.createdAt = now;
	}

	public void changeRole(ProjectRole role) {
		this.role = role;
	}
}
