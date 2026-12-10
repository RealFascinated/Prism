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
 * A row of {@code dashboard_revisions}: an immutable snapshot of a dashboard's name and definition. Only the startup
 * upgrade rewrites a definition, through
 * {@link cc.fascinated.prism.analytics.dashboard.repository.DashboardRevisionRepository#migrateDefinition}.
 */
@Entity
@Table(name = "dashboard_revisions")
@Getter
@NoArgsConstructor
public class DashboardRevisionRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "dashboard_id", nullable = false)
	private UUID dashboardId;

	@Column(name = "revision_number", nullable = false)
	private int revisionNumber;

	@Column(nullable = false)
	private String name;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, columnDefinition = "jsonb")
	private String definition;

	@Column(name = "definition_version", nullable = false)
	private int definitionVersion;

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "restored_from_number")
	private Integer restoredFromNumber;

	@Column
	private String source;

	public DashboardRevisionRow(UUID dashboardId, int revisionNumber, String name, String definition,
		int definitionVersion, UUID createdBy, Instant createdAt, Integer restoredFromNumber,
		String source) {
		this.dashboardId = dashboardId;
		this.revisionNumber = revisionNumber;
		this.name = name;
		this.definition = definition;
		this.definitionVersion = definitionVersion;
		this.createdBy = createdBy;
		this.createdAt = createdAt;
		this.restoredFromNumber = restoredFromNumber;
		this.source = source;
	}
}
