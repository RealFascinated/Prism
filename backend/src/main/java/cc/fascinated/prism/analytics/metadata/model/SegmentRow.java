package cc.fascinated.prism.analytics.metadata.model;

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
 * A row of {@code saved_segments}: one named actor predicate of a project. The predicate is stored as the JSON of its
 * typed tree.
 */
@Entity
@Table(name = "saved_segments")
@Getter
@NoArgsConstructor
public class SegmentRow {

	/** The only segment kind: a predicate over actor membership. */
	public static final String KIND_ACTORS = "actors";

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "project_id", nullable = false)
	private UUID projectId;

	@Column(name = "revision", nullable = false)
	private long revision;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "kind", nullable = false)
	private String kind;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "predicate", nullable = false, columnDefinition = "jsonb")
	private String predicate;

	/**
	 * Creates a row at its first revision.
	 *
	 * @param projectId the project the segment belongs to
	 * @param name the segment's name, unique within the project
	 * @param predicate the predicate as JSON
	 * @param updatedAt the server time of the write
	 */
	public SegmentRow(UUID projectId, String name, String predicate, Instant updatedAt) {
		this.projectId = projectId;
		this.name = name;
		this.kind = KIND_ACTORS;
		this.predicate = predicate;
		this.updatedAt = updatedAt;
		this.revision = 1;
	}
}
