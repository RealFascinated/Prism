package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.document.LiveSessions.LiveSession;
import cc.fascinated.prism.analytics.actor.tile.TileChanges;
import java.util.List;

/**
 * What one commit of an actor kind changes besides the changed documents, which are written before it.
 *
 * @param before what is committed
 * @param after  what to commit
 * @param counts what the changed documents add to the stored counts
 * @param live   the changed running sessions
 */
record Publication(KindHead before, KindHead after, TileChanges counts, List<LiveSession> live) {
}
