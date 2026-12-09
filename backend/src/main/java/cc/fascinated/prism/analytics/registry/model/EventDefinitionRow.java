package cc.fascinated.prism.analytics.registry.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code event_definitions}. Rows are only written by the registry refresh, as upserts.
 */
@Entity
@Table(name = "event_definitions")
@Getter
@NoArgsConstructor
public class EventDefinitionRow {

	@EmbeddedId
	private EventDefinitionId id;

	@Column(name = "first_seen", nullable = false)
	private Instant firstSeen;

	@Column(name = "last_seen", nullable = false)
	private Instant lastSeen;
}
