package cc.fascinated.prism.analytics.game.minecraft.session;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.ActorScopeSessionTopology;
import cc.fascinated.prism.analytics.actor.service.maintenance.PartitionResolver;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.PartitionSegment;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionReplay;
import cc.fascinated.prism.analytics.actor.service.session.SessionTopology;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * The Minecraft session topology. A proxy's network stream forms network sessions whose switches split them into
 * per-server visits; a backend stream forms per-server visits, and the backend's own network sessions where no proxy
 * session covers them. Each source is authoritative at its own scope: a proxy session at network scope, a backend visit
 * per server. Stream roles come from the pack: the stream that moves partitions is the proxy's, the other is the backend's.
 */
@Component
public class MinecraftSessionTopology implements SessionTopology {

	private static final String ID = "minecraft";

	/**
	 * The partition key of a proxy visit whose backend name resolves to no server or to two. The frontend names it
	 * "Unknown server", so it must match the key the server labels resolve.
	 */
	public static final String UNKNOWN_SERVER_PARTITION = "unknown-server";

	private final PartitionResolver partitionResolver;

	/**
	 * Creates the topology.
	 *
	 * @param partitionResolver resolves the backend names a proxy reports to registered servers
	 */
	public MinecraftSessionTopology(PartitionResolver partitionResolver) {
		this.partitionResolver = partitionResolver;
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public boolean supports(ActorRules rules) {
		return rules.mode() == ActorRules.Mode.LIFECYCLE && rules.streams().size() == 2
			&& rules.streams().stream().filter(ActorRules.Stream::movesPartition).count() == 1;
	}

	@Override
	public List<SessionInterval> build(UUID projectId, ActorRules rules, List<SessionReplay.Result> results) {
		ActorRules.Stream proxyStream = onlyStream(rules, true);
		ActorRules.Stream backendStream = onlyStream(rules, false);
		List<SessionInterval> proxySessions = sessionsOf(results, proxyStream.id());
		List<SessionInterval> backendVisits = sessionsOf(results, backendStream.id());
		List<Range> proxyConnected = normalizeRanges(proxySessions, SessionInterval::connectedRanges);
		List<Range> backendActive = normalizeRanges(backendVisits, SessionInterval::activeRanges);
		Map<String, List<Range>> backendByPartition = connectedByPartition(backendVisits);
		Map<String, UUID> resolvedPartitions = partitionResolver.resolvePartitions(projectId,
			segmentPartitionNames(proxySessions));

		List<SessionInterval> sessions = new ArrayList<>(networkSessions(projectId, rules, proxyStream, backendStream,
			proxySessions, backendVisits, proxyConnected, backendActive));
		sessions.addAll(backendVisits);
		sessions.addAll(proxyVisits(proxyStream, proxySessions, backendByPartition, resolvedPartitions));
		return SessionInterval.longestPerKey(sessions);
	}

	/**
	 * Builds the network sessions of one actor. A proxy session is authoritative; a backend visit becomes a network
	 * session only where no proxy session covers its connected time, and overlapping rows count each millisecond once.
	 * A bare entry is left to the backend visit it opened.
	 */
	private List<SessionInterval> networkSessions(UUID projectId, ActorRules rules, ActorRules.Stream proxyStream,
		ActorRules.Stream backendStream, List<SessionInterval> proxySessions, List<SessionInterval> backendVisits,
		List<Range> proxyConnected, List<Range> backendActive) {
		List<SessionInterval> candidates = new ArrayList<>();
		for (SessionInterval proxySession : proxySessions) {
			if (isBareEntry(proxySession, backendVisits)) {
				continue;
			}
			candidates.add(candidate(proxyStream, "", proxySession,
				TimeRanges.intersect(backendActive, proxySession.connectedRanges())));
		}
		for (SessionInterval backendVisit : backendVisits) {
			boolean coveredByProxy = overlaps(proxyConnected, backendVisit.connectedRanges());
			if (!coveredByProxy) {
				candidates.add(candidate(backendStream, backendVisit.partitionKey(), backendVisit, backendVisit.activeRanges()));
			}
		}
		SessionReplay.Result candidateResult = new SessionReplay.Result(null, candidates,
			new SessionReplay.Counts(0, 0, 0, 0, 0));
		return new ActorScopeSessionTopology().build(projectId, rules, List.of(candidateResult));
	}

	/**
	 * Tells whether a proxy session is only a join that a backend visit accounts for. A server without a proxy reports
	 * each entry this way, just before its own join and with no heartbeat or quit to follow. The visit may have started
	 * earlier, when a rejoin within grace continued it. An entry at the very start of a visit is left to
	 * {@link SessionInterval#longestPerKey}.
	 */
	private static boolean isBareEntry(SessionInterval proxySession, List<SessionInterval> backendVisits) {
		long enteredAt = proxySession.startAt();
		return proxySession.connectedRanges().isEmpty() && backendVisits.stream()
			.anyMatch((visit) -> visit.endAt() > enteredAt
				&& visit.startAt() - enteredAt < SessionReplay.IDLE_TIMEOUT_MILLIS);
	}

	/**
	 * Splits each proxy session at its switches into per-server visits. A visit is dropped where a backend visit of the
	 * same actor on the same registered server overlaps it. A name that resolves to no server, or to two, is never dropped
	 * and is keyed by {@link #UNKNOWN_SERVER_PARTITION}, so the raw name does not leak into the partition keys.
	 *
	 * @param proxyStream the stream that moves partitions
	 * @param proxySessions the proxy's network sessions of the actor
	 * @param backendByPartition the backend visits' connected ranges per registered partition key
	 * @param resolvedPartitions the unambiguous server ID of each proxy backend name mentioned by the actor
	 * @return the proxy visits, one per segment that has connected time
	 */
	private List<SessionInterval> proxyVisits(ActorRules.Stream proxyStream, List<SessionInterval> proxySessions,
		Map<String, List<Range>> backendByPartition, Map<String, UUID> resolvedPartitions) {
		List<SessionInterval> visits = new ArrayList<>();
		for (SessionInterval proxySession : proxySessions) {
			List<Range> sessionConnected = TimeRanges.normalize(proxySession.connectedRanges());
			List<PartitionSegment> segments = proxySession.partitionSegments();
			for (int index = 0; index < segments.size(); index++) {
				PartitionSegment segment = segments.get(index);
				List<Range> connected = clip(sessionConnected, segment.startAt(), segment.endAt());
				if (connected.isEmpty()) {
					continue;
				}
				UUID serverId = resolvedPartitions.get(segment.partitionKey());
				String partitionKey = serverId == null ? UNKNOWN_SERVER_PARTITION : serverId.toString();
				if (serverId != null && backendVisitOverlaps(backendByPartition, partitionKey, connected)) {
					continue;
				}
				boolean lastSegment = index == segments.size() - 1;
				visits.add(new SessionInterval(proxyStream.id(), Scope.PARTITION, partitionKey,
					connected.getFirst().start(), connected.getLast().end(), connected, List.of(),
					lastSegment ? proxySession.closeReason() : CloseReason.NEXT_JOIN, proxySession.leftCensored() && index == 0,
					proxySession.graceMillis(), proxySession.attributes(), List.of()));
			}
		}
		return visits;
	}

	private static List<Range> clip(List<Range> ranges, long start, long end) {
		if (start >= end) {
			return List.of();
		}
		List<Range> clipped = new ArrayList<>();
		for (Range range : ranges) {
			if (range.end() <= start) {
				continue;
			}
			if (range.start() >= end) {
				break;
			}
			clipped.add(new Range(Math.max(range.start(), start), Math.min(range.end(), end)));
		}
		return List.copyOf(clipped);
	}

	private static boolean backendVisitOverlaps(Map<String, List<Range>> backendByPartition, String partitionKey,
		List<Range> connected) {
		List<Range> ranges = backendByPartition.get(partitionKey);
		return ranges != null && overlaps(ranges, connected);
	}

	private static List<Range> normalizeRanges(List<SessionInterval> sessions,
		Function<SessionInterval, List<Range>> rangesOf) {
		List<Range> ranges = new ArrayList<>();
		for (SessionInterval session : sessions) {
			ranges.addAll(rangesOf.apply(session));
		}
		return TimeRanges.normalize(ranges);
	}

	private static Map<String, List<Range>> connectedByPartition(List<SessionInterval> backendVisits) {
		Map<String, List<Range>> raw = new HashMap<>();
		for (SessionInterval visit : backendVisits) {
			raw.computeIfAbsent(visit.partitionKey(), (key) -> new ArrayList<>()).addAll(visit.connectedRanges());
		}
		Map<String, List<Range>> normalized = new HashMap<>(raw.size());
		for (Map.Entry<String, List<Range>> entry : raw.entrySet()) {
			normalized.put(entry.getKey(), TimeRanges.normalize(entry.getValue()));
		}
		return normalized;
	}

	private static Set<String> segmentPartitionNames(List<SessionInterval> proxySessions) {
		Set<String> names = new HashSet<>();
		for (SessionInterval session : proxySessions) {
			for (PartitionSegment segment : session.partitionSegments()) {
				if (!segment.partitionKey().isEmpty()) {
					names.add(segment.partitionKey());
				}
			}
		}
		return names;
	}

	private static SessionInterval candidate(ActorRules.Stream stream, String partitionKey, SessionInterval source,
		List<Range> activeRanges) {
		return new SessionInterval(stream.id(), Scope.PARTITION, partitionKey, source.startAt(), source.endAt(),
			source.connectedRanges(), activeRanges, source.closeReason(), source.leftCensored(), source.graceMillis(),
			source.attributes(), List.of());
	}

	private static boolean overlaps(List<Range> left, List<Range> right) {
		return !TimeRanges.intersect(left, right).isEmpty();
	}

	private static ActorRules.Stream onlyStream(ActorRules rules, boolean movesPartition) {
		List<ActorRules.Stream> matching = rules.streams().stream()
			.filter((stream) -> stream.movesPartition() == movesPartition)
			.toList();
		if (matching.size() != 1) {
			throw new IllegalArgumentException(
				"the Minecraft topology needs exactly one stream with movesPartition " + movesPartition);
		}
		return matching.getFirst();
	}

	private static List<SessionInterval> sessionsOf(List<SessionReplay.Result> results, String streamId) {
		return results.stream()
			.filter((result) -> streamId.equals(result.streamId()))
			.flatMap((result) -> result.sessions().stream())
			.toList();
	}
}
