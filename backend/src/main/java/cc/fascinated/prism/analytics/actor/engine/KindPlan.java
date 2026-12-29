package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayLane;
import cc.fascinated.prism.analytics.actor.service.session.topology.SessionTopologies;
import cc.fascinated.prism.analytics.actor.service.session.topology.SessionTopology;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What the engine does with the events of one actor kind, worked out once from its rules: which events and properties it
 * reads, which of them form sessions, and which count the actor as seen.
 */
public final class KindPlan {

	private final ActorRules rules;
	private final SessionTopology topology;
	private final List<ReplayLane> lanes;
	private final Map<String, Meaning> meanings;
	private final Meaning otherEvents;
	private final Set<String> names;
	private final Set<String> propertyKeys;
	private final List<Integer> activityStreams;

	private KindPlan(ActorRules rules, SessionTopology topology, Map<String, Meaning> meanings, Meaning otherEvents) {
		this.rules = rules;
		this.topology = topology;
		this.lanes = ReplayLane.of(rules);
		this.meanings = Map.copyOf(meanings);
		this.otherEvents = otherEvents;
		boolean readsEverything = otherEvents.isObservation();
		Set<String> readNames = new TreeSet<>(meanings.keySet());
		Set<String> keys = new TreeSet<>();
		for (ReplayLane lane : lanes) {
			readNames.addAll(lane.names());
			keys.addAll(lane.propertyKeys());
			readsEverything |= lane.names().isEmpty();
		}
		if (rules.partition() != null) {
			keys.add(rules.partition());
		}
		meanings.values().stream().map(Meaning::partitionTo).filter(Objects::nonNull).forEach(keys::add);
		this.names = readsEverything ? Set.of() : Set.copyOf(readNames);
		this.propertyKeys = Collections.unmodifiableSet(keys);
		List<Integer> measuring = new ArrayList<>();
		for (int index = 0; index < streams().size(); index++) {
			if (streams().get(index).keys().activity() != null) {
				measuring.add(index);
			}
		}
		this.activityStreams = List.copyOf(measuring);
	}

	/**
	 * What an event says about the actor besides its sessions.
	 *
	 * @param streams a bit for each lifecycle stream the event proves the actor was seen on, in declaration order; the
	 *                first bit for a kind without streams
	 * @param activity whether the event is one of the kind's activity events
	 * @param entry whether the event is the project type's first activity
	 * @param touches the acquisition dimensions the event can be the first touch of
	 * @param partitionTo the property that can name the partition when the event does not carry its own, or {@code null}
	 */
	public record Meaning(int streams, boolean activity, boolean entry, Set<String> touches, String partitionTo) {

		/**
		 * @return whether the event is stored as an observation of its day
		 */
		public boolean isObservation() {
			return streams != 0 || activity || entry;
		}
	}

	/**
	 * Works out the plan of a kind.
	 *
	 * @param rules the rules
	 * @param pack the project type, which names the first activity and the topology
	 * @param topologies the registered topologies
	 * @return the plan
	 */
	public static KindPlan of(ActorRules rules, ProjectPack pack, SessionTopologies topologies) {
		Map<String, Meaning> meanings = new HashMap<>();
		boolean everyEventIsActivity = rules.activity().isEmpty();
		List<ActorRules.Stream> streams = rules.streams() == null ? List.of() : rules.streams();
		Meaning otherEvents = new Meaning(streams.isEmpty() && everyEventIsActivity ? 1 : 0, everyEventIsActivity, false,
			Set.of(), null);
		for (String name : rules.activity()) {
			merge(meanings, otherEvents, name, new Meaning(streams.isEmpty() ? 1 : 0, true, false, Set.of(), null));
		}
		for (int index = 0; index < streams.size(); index++) {
			ActorRules.Stream stream = streams.get(index);
			for (String name : new String[] {stream.join(), stream.heartbeat()}) {
				if (name != null) {
					merge(meanings, otherEvents, name,
						new Meaning(1 << index, false, false, Set.of(), stream.keys().partitionTo()));
				}
			}
		}
		for (String name : pack.firstActivityNames()) {
			merge(meanings, otherEvents, name, new Meaning(0, false, true, Set.of(), null));
		}
		if (rules.acquisition() != null) {
			String firstActivity = pack.firstActivityNames().stream().findFirst().orElse(null);
			for (Acquisition acquisition : rules.acquisition()) {
				String name = acquisition.event() != null ? acquisition.event() : firstActivity;
				if (name != null) {
					merge(meanings, otherEvents, name, new Meaning(0, false, false, Set.of(acquisition.key()), null));
				}
			}
		}
		return new KindPlan(rules, topologies.forRules(pack.sessionTopology(), rules).forOneKind(),
			meanings, otherEvents);
	}

	private static void merge(Map<String, Meaning> meanings, Meaning otherEvents, String name, Meaning added) {
		meanings.merge(name, combine(otherEvents, added), KindPlan::combine);
	}

	private static Meaning combine(Meaning first, Meaning second) {
		return new Meaning(first.streams() | second.streams(), first.activity() || second.activity(),
			first.entry() || second.entry(),
			Stream.concat(first.touches().stream(), second.touches().stream()).collect(Collectors.toUnmodifiableSet()),
			first.partitionTo() != null ? first.partitionTo() : second.partitionTo());
	}

	public ActorRules rules() {
		return rules;
	}

	public SessionTopology topology() {
		return topology;
	}

	public List<ReplayLane> lanes() {
		return lanes;
	}

	/**
	 * @return the lifecycle streams in declaration order, empty for a kind without them
	 */
	public List<ActorRules.Stream> streams() {
		return rules.streams() == null ? List.of() : rules.streams();
	}

	/**
	 * @return the names of the streams that report active time
	 */
	public List<String> activityStreams() {
		return activityStreams.stream().map((index) -> streams().get(index).id()).toList();
	}

	/**
	 * Tells whether an event can matter to the kind at all.
	 *
	 * @param event an event of the kind
	 * @return whether it is one of the kind's events
	 */
	public boolean reads(ActorEvent event) {
		return names.isEmpty() || names.contains(event.name());
	}

	/**
	 * Tells what an event says about its actor.
	 *
	 * @param event the event
	 * @return the meaning, one that is no observation for an event that says nothing
	 */
	public Meaning meaningOf(ActorEvent event) {
		return meanings.getOrDefault(event.name(), otherEvents);
	}

	/**
	 * @return the event names the engine reads, empty when it reads every event of the kind
	 */
	public Set<String> names() {
		return names;
	}

	/**
	 * @return whether the kind has acquisition dimensions an event can answer
	 */
	public boolean readsTouches() {
		return meanings.values().stream().anyMatch((meaning) -> !meaning.touches().isEmpty());
	}

	/**
	 * @return the property keys the engine reads
	 */
	public Set<String> propertyKeys() {
		return propertyKeys;
	}

	/**
	 * Tells whether the stored sessions show which streams and partitions the actor was at before.
	 *
	 * @return {@code true} when a stream and partition without a stored session never had one
	 */
	public boolean storesEveryTrack() {
		boolean onlyOne = streams().size() == 1 && (rules.partition() == null || streams().getFirst().movesPartition());
		return onlyOne || topology.storesEveryTrack();
	}

	/**
	 * @return the silence after which nothing earlier can still join on to what follows, in milliseconds
	 */
	public long lookbackMillis() {
		return ReplayLane.lookbackMillis(rules);
	}
}
