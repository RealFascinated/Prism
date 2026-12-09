package cc.fascinated.prism.analytics.registry.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A row of {@code property_definitions}. Rows are only written by the registry refresh, as upserts.
 */
@Entity
@Table(name = "property_definitions")
@Getter
@NoArgsConstructor
public class PropertyDefinitionRow {

	@EmbeddedId
	private PropertyDefinitionId id;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "observed_types", nullable = false, columnDefinition = "text[]")
	private List<String> observedTypes;

	@Column(name = "first_seen", nullable = false)
	private Instant firstSeen;

	@Column(name = "last_seen", nullable = false)
	private Instant lastSeen;
}
