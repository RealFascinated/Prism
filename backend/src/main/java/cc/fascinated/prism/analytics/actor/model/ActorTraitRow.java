package cc.fascinated.prism.analytics.actor.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * The latest trait snapshot of one actor. Only the newest snapshot is kept, so a row is replaced in place by the upsert
 * in {@code ActorTraitRepository}, which is the only writer.
 */
@Entity
@Table(name = "actor_traits")
@IdClass(ActorKey.class)
@Getter
@NoArgsConstructor
public class ActorTraitRow {

	@Id
	@Column(name = "project_id", nullable = false)
	private UUID projectId;

	@Id
	@Column(name = "actor_kind", nullable = false)
	private String actorKind;

	@Id
	@Column(name = "actor_id", nullable = false)
	private String actorId;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "traits", nullable = false, columnDefinition = "jsonb")
	private String traits;

	@Column(name = "observed_at", nullable = false)
	private Instant observedAt;
}
