package cc.fascinated.prism.analytics.actor.service.session.topology;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The generic topology for kinds with one stream or with web visits: every session counts at actor scope only. Sessions
 * of different partitions may overlap, so each session keeps only the connected time no earlier-starting session already
 * covers, and an actor's connected time is never counted twice.
 */
@Component
public final class ActorScopeSessionTopology implements SessionTopology {

	@Override
	public String id() {
		return "default";
	}

	@Override
	public List<SessionInterval> build(UUID projectId, ActorRules rules, List<SessionReplay.Result> results) {
		List<SessionInterval> ordered = results.stream()
			.flatMap((result) -> result.sessions().stream())
			.sorted(Comparator.comparingLong(SessionInterval::startAt).thenComparing(SessionInterval::partitionKey))
			.toList();
		List<Range> covered = new ArrayList<>();
		List<SessionInterval> actorSessions = new ArrayList<>();
		for (SessionInterval session : ordered) {
			if (session.connectedRanges().isEmpty()) {
				actorSessions.add(withScope(session, session.startAt(), session.endAt(), session.connectedRanges(),
					session.activeRanges()));
				continue;
			}
			List<Range> connected = TimeRanges.normalize(session.connectedRanges());
			List<Range> remaining = TimeRanges.subtract(connected, covered);
			if (remaining.isEmpty()) {
				continue;
			}
			covered = TimeRanges.normalize(Stream.concat(covered.stream(), remaining.stream()).toList());
			actorSessions.add(withScope(session, remaining.getFirst().start(), remaining.getLast().end(), remaining,
				TimeRanges.intersect(session.activeRanges(), remaining)));
		}
		return SessionInterval.longestPerKey(actorSessions);
	}

	private static SessionInterval withScope(SessionInterval source, long startAt, long endAt, List<Range> connected,
		List<Range> active) {
		return new SessionInterval(source.streamId(), Scope.ACTOR, "", startAt, endAt, connected, active,
			source.closeReason(), source.leftCensored(), source.graceMillis(), source.attributes(), List.of());
	}
}
