package cc.fascinated.prism.identity.invite.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

/**
 * The composite primary key of {@code invite_project_grants}.
 */
@Embeddable
public record InviteProjectGrantId(
	@Column(name = "invite_id") UUID inviteId,
	@Column(name = "project_id") UUID projectId) implements Serializable {
}
