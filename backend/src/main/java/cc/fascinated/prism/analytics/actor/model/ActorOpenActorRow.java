package cc.fascinated.prism.analytics.actor.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One actor of one published kind that has an open or pending session, so a publication replays it without scanning
 * {@code actor_sessions}. Rows are written in the publication transaction with the kind's published revision.
 */
@Entity
@Table(name = "actor_open_actors")
@IdClass(ActorKey.class)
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
}
