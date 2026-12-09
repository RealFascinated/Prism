package cc.fascinated.prism.identity.invite.model;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code invite_project_grants}: a project role an invite hands out when it is accepted. The org id is
 * stored alongside so the database can enforce that the invite and the project share an org.
 */
@Entity
@Table(name = "invite_project_grants")
@Getter
@NoArgsConstructor
public class InviteProjectGrantRow {

	@EmbeddedId
	private InviteProjectGrantId id;

	@Column(name = "org_id", nullable = false)
	private UUID orgId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ProjectRole role;

	public InviteProjectGrantRow(InviteProjectGrantId id, UUID orgId, ProjectRole role) {
		this.id = id;
		this.orgId = orgId;
		this.role = role;
	}
}
