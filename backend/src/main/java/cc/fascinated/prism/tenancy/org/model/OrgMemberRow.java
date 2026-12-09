package cc.fascinated.prism.tenancy.org.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code org_members}: one user's role in one organisation.
 */
@Entity
@Table(name = "org_members")
@Getter
@NoArgsConstructor
public class OrgMemberRow {

	@EmbeddedId
	private OrgMemberId id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private OrgRole role;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	public OrgMemberRow(OrgMemberId id, OrgRole role, Instant now) {
		this.id = id;
		this.role = role;
		this.createdAt = now;
	}

	public void changeRole(OrgRole role) {
		this.role = role;
	}
}
