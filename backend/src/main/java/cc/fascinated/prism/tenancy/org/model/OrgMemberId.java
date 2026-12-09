package cc.fascinated.prism.tenancy.org.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

/**
 * The composite primary key of {@code org_members}.
 */
@Embeddable
public record OrgMemberId(
	@Column(name = "org_id") UUID orgId,
	@Column(name = "user_id") UUID userId) implements Serializable {
}
