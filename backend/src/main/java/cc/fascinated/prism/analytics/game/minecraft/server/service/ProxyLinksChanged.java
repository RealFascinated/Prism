package cc.fascinated.prism.analytics.game.minecraft.server.service;

import java.util.UUID;

/**
 * Published when a server's proxy link is created or moved, so the sessions that read the links are rebuilt. Sent as an
 * event rather than a direct call because the actor kinds depend on the session topologies, which depend on this
 * service; a direct dependency would close a bean cycle.
 *
 * @param projectId the project whose proxy links changed
 */
public record ProxyLinksChanged(UUID projectId) {
}
