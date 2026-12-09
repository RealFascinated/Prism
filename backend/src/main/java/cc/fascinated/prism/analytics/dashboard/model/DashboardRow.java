package cc.fascinated.prism.analytics.dashboard.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * A row of {@code dashboards}. Changes after creation go through
 * {@link cc.fascinated.prism.analytics.dashboard.repository.DashboardRepository#updateIfVersion} so that the version check and
 * the write are one atomic statement.
 */
@Entity
@Table(name = "dashboards")
@Getter
@NoArgsConstructor
public class DashboardRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "project_id", nullable = false)
	private UUID projectId;

	@Column(nullable = false)
	private String name;

	/** The validated definition document as JSON text. */
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, columnDefinition = "jsonb")
	private String definition;

	@Column(name = "definition_version", nullable = false)
	private int definitionVersion;

	@Column(nullable = false)
	private int version;

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public DashboardRow(UUID projectId, String name, String definition, int definitionVersion,
		UUID createdBy, Instant now) {
		this.projectId = projectId;
		this.name = name;
		this.definition = definition;
		this.definitionVersion = definitionVersion;
		this.version = 1;
		this.createdBy = createdBy;
		this.createdAt = now;
		this.updatedAt = now;
	}
}
