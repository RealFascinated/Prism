package cc.fascinated.prism.analytics.registry.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

/**
 * The composite primary key of {@code event_definitions}.
 */
@Embeddable
public record EventDefinitionId(
	@Column(name = "project_id") UUID projectId,
	@Column(name = "event_name") String eventName) implements Serializable {
}
