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
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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

		List<SessionInterval> sessions = new ArrayList<>(
			networkSessions(projectId, rules, proxyStream, backendStream, proxySessions, backendVisits));
		sessions.addAll(backendVisits);
		sessions.addAll(proxyVisits(projectId, proxyStream, proxySessions, backendVisits));
		sessions.sort(Comparator.comparingLong(SessionInterval::startAt).thenComparing(SessionInterval::partitionKey));
		return sessions;
	}

	/**
	 * Builds the network sessions of one actor. A proxy session is authoritative; a backend visit becomes a network
	 * session only where no proxy session covers its connected time, and overlapping rows count each millisecond once.
	 */
	private List<SessionInterval> networkSessions(UUID projectId, ActorRules rules, ActorRules.Stream proxyStream,
		ActorRules.Stream backendStream, List<SessionInterval> proxySessions, List<SessionInterval> backendVisits) {
		List<SessionInterval> candidates = new ArrayList<>();
		for (SessionInterval proxySession : proxySessions) {
			candidates.add(candidate(proxyStream, "", proxySession, clippedActivity(proxySession, backendVisits)));
		}
		for (SessionInterval backendVisit : backendVisits) {
			boolean coveredByProxy = proxySessions.stream()
				.anyMatch((proxySession) -> overlaps(proxySession.connectedRanges(), backendVisit.connectedRanges()));
			if (!coveredByProxy) {
				candidates.add(candidate(backendStream, backendVisit.partitionKey(), backendVisit, backendVisit.activeRanges()));
			}
		}
		SessionReplay.Result candidateResult = new SessionReplay.Result(null, candidates,
			new SessionReplay.Counts(0, 0, 0, 0, 0));
		return new ActorScopeSessionTopology().build(projectId, rules, List.of(candidateResult));
	}

	/**
	 * Splits each proxy session at its switches into per-server visits. A visit is dropped where a backend visit of the
	 * same actor on the same registered server overlaps it. A name that resolves to no server, or to two, is never dropped
	 * and is keyed by {@link #UNKNOWN_SERVER_PARTITION}, so the raw name does not leak into the partition keys.
	 *
	 * @param projectId the project the sessions belong to
	 * @param proxyStream the stream that moves partitions
	 * @param proxySessions the proxy's network sessions of the actor
	 * @param backendVisits the backend's visits of the actor, used to drop duplicates
	 * @return the proxy visits, one per segment that has connected time
	 */
	private List<SessionInterval> proxyVisits(UUID projectId, ActorRules.Stream proxyStream,
		List<SessionInterval> proxySessions, List<SessionInterval> backendVisits) {
		List<SessionInterval> visits = new ArrayList<>();
		for (SessionInterval proxySession : proxySessions) {
			List<PartitionSegment> segments = proxySession.partitionSegments();
			for (int index = 0; index < segments.size(); index++) {
				PartitionSegment segment = segments.get(index);
				List<Range> connected = TimeRanges.intersect(proxySession.connectedRanges(),
					List.of(new Range(segment.startAt(), segment.endAt())));
				if (connected.isEmpty()) {
					continue;
				}
				Optional<UUID> serverId = partitionResolver.resolvePartition(projectId, segment.partitionKey());
				String partitionKey = serverId.map(UUID::toString).orElse(UNKNOWN_SERVER_PARTITION);
				if (serverId.isPresent() && backendVisitOverlaps(backendVisits, partitionKey, connected)) {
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

	private static boolean backendVisitOverlaps(List<SessionInterval> backendVisits, String partitionKey,
		List<Range> connected) {
		return backendVisits.stream().anyMatch((visit) -> partitionKey.equals(visit.partitionKey())
			&& overlaps(visit.connectedRanges(), connected));
	}

	/**
	 * Clips the backend activity of the actor into a proxy session, so network-scope active time counts only the time the
	 * player was connected to a proxied backend.
	 */
	private static List<Range> clippedActivity(SessionInterval proxySession, List<SessionInterval> backendVisits) {
		List<Range> active = new ArrayList<>();
		for (SessionInterval backendVisit : backendVisits) {
			active.addAll(TimeRanges.intersect(backendVisit.activeRanges(), proxySession.connectedRanges()));
		}
		return TimeRanges.normalize(active);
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
