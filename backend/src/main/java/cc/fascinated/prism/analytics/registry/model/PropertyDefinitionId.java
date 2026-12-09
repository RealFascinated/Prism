package cc.fascinated.prism.analytics.registry.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

/**
 * The composite primary key of {@code property_definitions}.
 */
@Embeddable
public record PropertyDefinitionId(
	@Column(name = "project_id") UUID projectId,
	@Column(name = "event_name") String eventName,
	@Column(name = "key") String key) implements Serializable {
}
