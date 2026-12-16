package cc.fascinated.prism.analytics.actor.model;

import java.util.UUID;

/**
 * An enabled actor kind whose project history must be in {@code actor_day}.
 *
 * @param projectId the project
 * @param kind the actor kind
 * @param retentionDays the project's retention, which bounds the months that must be backfilled
 */
public record ActorBackfillTarget(UUID projectId, String kind, int retentionDays) {
}
