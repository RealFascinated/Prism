package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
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
			List<Range> remaining = subtractSorted(connected, covered);
			if (remaining.isEmpty()) {
				continue;
			}
			covered = unionSorted(covered, remaining);
			actorSessions.add(withScope(session, remaining.getFirst().start(), remaining.getLast().end(), remaining,
				TimeRanges.intersect(session.activeRanges(), remaining)));
		}
		return actorSessions.stream()
			.sorted(Comparator.comparingLong(SessionInterval::startAt).thenComparing(SessionInterval::partitionKey))
			.toList();
	}

	private static List<Range> subtractSorted(List<Range> ranges, List<Range> covered) {
		if (covered.isEmpty()) {
			return ranges;
		}
		List<Range> remaining = new ArrayList<>();
		int holeIndex = 0;
		for (Range range : ranges) {
			long start = range.start();
			long end = range.end();
			while (holeIndex < covered.size() && covered.get(holeIndex).end() <= start) {
				holeIndex++;
			}
			int cursor = holeIndex;
			while (cursor < covered.size() && covered.get(cursor).start() < end) {
				Range hole = covered.get(cursor);
				if (hole.start() > start) {
					remaining.add(new Range(start, Math.min(end, hole.start())));
				}
				start = Math.max(start, hole.end());
				if (start >= end) {
					break;
				}
				cursor++;
			}
			holeIndex = cursor;
			if (start < end) {
				remaining.add(new Range(start, end));
			}
		}
		return List.copyOf(remaining);
	}

	private static List<Range> unionSorted(List<Range> covered, List<Range> added) {
		List<Range> merged = new ArrayList<>(covered.size() + added.size());
		int coveredIndex = 0;
		int addedIndex = 0;
		while (coveredIndex < covered.size() || addedIndex < added.size()) {
			Range next;
			if (addedIndex == added.size()
				|| (coveredIndex < covered.size() && covered.get(coveredIndex).start() <= added.get(addedIndex).start())) {
				next = covered.get(coveredIndex++);
			} else {
				next = added.get(addedIndex++);
			}
			if (!merged.isEmpty() && next.start() <= merged.getLast().end()) {
				Range previous = merged.getLast();
				merged.set(merged.size() - 1, new Range(previous.start(), Math.max(previous.end(), next.end())));
			} else {
				merged.add(next);
			}
		}
		return List.copyOf(merged);
	}

	private static SessionInterval withScope(SessionInterval source, long startAt, long endAt, List<Range> connected,
		List<Range> active) {
		return new SessionInterval(source.streamId(), Scope.ACTOR, "", startAt, endAt, connected, active,
			source.closeReason(), source.leftCensored(), source.graceMillis(), source.attributes(), List.of());
	}
}
