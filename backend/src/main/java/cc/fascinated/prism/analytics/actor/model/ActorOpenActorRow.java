package cc.fascinated.prism.analytics.actor.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One actor of one published kind that has an open or pending session, so a publication replays it without scanning
 * {@code actor_sessions}. Rows are written in the publication transaction with the kind's published revision.
 */
@Entity
@Table(name = "actor_open_actors")
@IdClass(ActorOpenActorRow.Key.class)
@Getter
@NoArgsConstructor
public class ActorOpenActorRow {

	@Id
	@Column(name = "project_id", nullable = false)
	private UUID projectId;

	@Id
	@Column(name = "actor_kind", nullable = false)
	private String actorKind;

	@Id
	@Column(name = "actor_id", nullable = false)
	private String actorId;

	/**
	 * The composite identity of one open actor row.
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
