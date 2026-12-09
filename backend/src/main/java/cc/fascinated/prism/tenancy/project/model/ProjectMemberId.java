package cc.fascinated.prism.tenancy.project.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

/**
 * The composite primary key of {@code project_members}.
 */
@Embeddable
public record ProjectMemberId(
	@Column(name = "project_id") UUID projectId,
	@Column(name = "user_id") UUID userId) implements Serializable {
}
