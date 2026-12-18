package cc.fascinated.prism.analytics.actor.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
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
@IdClass(ActorTraitRow.Key.class)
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

	@Column(name = "trait_revision", nullable = false)
	private UUID traitRevision;

	/**
	 * The composite identity of one actor's trait row.
	 */
	@NoArgsConstructor
	public static class Key implements Serializable {

		private static final long serialVersionUID = 1L;
		private UUID projectId;
		private String actorKind;
		private String actorId;

		public Key(UUID projectId, String actorKind, String actorId) {
			this.projectId = projectId;
			this.actorKind = actorKind;
			this.actorId = actorId;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) {
				return true;
			}
			if (!(other instanceof Key key)) {
				return false;
			}
			return Objects.equals(projectId, key.projectId) && Objects.equals(actorKind, key.actorKind)
				&& Objects.equals(actorId, key.actorId);
		}

		@Override
		public int hashCode() {
			return Objects.hash(projectId, actorKind, actorId);
		}
	}
}
