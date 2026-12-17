package cc.fascinated.prism.analytics.query.compiler.actor;

import java.util.List;

/**
 * A plan bound to one snapshot.
 *
 * @param statements the statements to run, empty when {@code building} or when every day lies after the watermark
 * @param building   whether the kind's history is still backfilling, so no result may be read yet
 * @param scan       the day bounds the statements read, which the result mapping needs to tell unavailable days apart
 * @param coverage   the snapshot's settlement and history start the results are mapped against
 */
public record CompiledActorQuery(List<ActorStatement> statements, boolean building, ActorScan scan,
	ActorCoverage coverage) {
}
