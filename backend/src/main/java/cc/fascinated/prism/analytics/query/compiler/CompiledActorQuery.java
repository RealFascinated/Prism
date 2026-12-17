package cc.fascinated.prism.analytics.query.compiler;

import java.util.List;

/**
 * A plan bound to one snapshot.
 *
 * @param statements the statements to run, empty when {@code building} or when every day lies after the watermark
 * @param building   whether the kind's history is still backfilling, so no result may be read yet
 */
public record CompiledActorQuery(List<ActorStatement> statements, boolean building) {
}
