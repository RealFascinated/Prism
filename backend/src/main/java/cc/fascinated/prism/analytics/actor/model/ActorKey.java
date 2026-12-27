package cc.fascinated.prism.analytics.actor.model;

import java.io.Serializable;
import java.util.UUID;

/**
 * The composite identity of a row kept once per actor of one kind.
 *
 * @param projectId the project the actor belongs to
 * @param actorKind the actor kind
 * @param actorId   the actor
 */
public record ActorKey(UUID projectId, String actorKind, String actorId) implements Serializable {
}
