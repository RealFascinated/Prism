package cc.fascinated.prism.analytics.actor.service.session.replay;

import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayEvent.Role;
import cc.fascinated.prism.analytics.ingest.validation.actor.ActorContextValidator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The events one replay of a kind takes and what they mean to it: the join, heartbeat, quit and switch of a lifecycle
 * stream, or the activity of an inactivity kind.
 */
public final class ReplayLane {

	private final ActorRules rules;
	private final ActorRules.Stream stream;
	private final Set<String> names;

	private ReplayLane(ActorRules rules, ActorRules.Stream stream) {
		this.rules = rules;
		this.stream = stream;
		this.names = stream == null ? Set.copyOf(rules.activity())
			: Stream.of(stream.join(), stream.heartbeat(), stream.quit(), stream.switchEvent()).filter(Objects::nonNull)
				.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Lists the lanes of a kind.
	 *
	 * @param rules the kind's rules
	 * @return one lane per lifecycle stream in declaration order, one for an inactivity kind, none for a kind without
	 *         sessions
	 */
	public static List<ReplayLane> of(ActorRules rules) {
		return switch (rules.mode()) {
			case NONE -> List.of();
			case INACTIVITY -> List.of(new ReplayLane(rules, null));
			case LIFECYCLE -> rules.streams().stream().map((stream) -> new ReplayLane(rules, stream)).toList();
		};
	}

	/**
	 * @return a replay with no events yet
	 */
	public SessionReplay newReplay() {
		return new SessionReplay(rules, stream);
	}

	/**
	 * @return the event names this lane takes, empty when it takes every event
	 */
	public Set<String> names() {
		return names;
	}

	/**
	 * @return the property keys this lane reads
	 */
	public Set<String> propertyKeys() {
		if (stream == null) {
			return Set.of();
		}
		ActorRules.StreamKeys keys = stream.keys();
		ActorRules.ActivityWindow window = keys.activity();
		return Stream.of(ActorContextValidator.LAYER_KEY, rules.partition(), keys.partitionTo(), keys.grace(),
				window == null ? null : window.activeKey(), window == null ? null : window.windowKey())
			.filter(Objects::nonNull).collect(Collectors.toCollection(TreeSet::new));
	}

	/**
	 * Tells whether the lane takes an event. A stream takes none of the events another layer reported, even under one of
	 * its names: a server without a proxy sends {@code network.join} for its own joins, which must not open a proxy
	 * session.
	 *
	 * @param event the stored event
	 * @return whether the replay takes it
	 */
	public boolean takes(ActorEvent event) {
		if (!names.isEmpty() && !names.contains(event.name())) {
			return false;
		}
		String layer = stream == null ? null : event.text(ActorContextValidator.LAYER_KEY);
		return layer == null || stream.layers().contains(layer);
	}

	/**
	 * Reduces an event this lane takes to what the replay reads.
	 *
	 * @param event the stored event
	 * @return the replay event
	 */
	public ReplayEvent toReplay(ActorEvent event) {
		if (stream == null) {
			return new ReplayEvent(event.at(), event.receivedAt(), event.group(), Role.EVIDENCE, "", null, null, null, null);
		}
		ActorRules.StreamKeys keys = stream.keys();
		ActorRules.ActivityWindow window = keys.activity();
		String partition = event.text(rules.partition());
		return new ReplayEvent(event.at(), event.receivedAt(), event.group(), roleOf(event.name()),
			partition == null ? "" : partition, event.text(keys.partitionTo()), event.millis(keys.grace()),
			window == null ? null : event.millis(window.activeKey()),
			window == null ? null : event.millis(window.windowKey()));
	}

	private Role roleOf(String name) {
		if (name.equals(stream.join())) {
			return Role.JOIN;
		}
		if (name.equals(stream.quit())) {
			return Role.QUIT;
		}
		return name.equals(stream.heartbeat()) ? Role.HEARTBEAT : Role.MOVE;
	}

	/**
	 * Finds the silence after which nothing earlier can still join on to what follows: the longest reconnect grace or
	 * idle timeout of the kind's streams, or the inactivity gap less the millisecond at which a new visit begins.
	 *
	 * @param rules the kind's rules
	 * @return the silence in milliseconds, 0 for a kind without sessions
	 */
	public static long lookbackMillis(ActorRules rules) {
		if (rules.mode() == Mode.NONE) {
			return 0;
		}
		if (rules.mode() == Mode.INACTIVITY) {
			return rules.inactivitySeconds() * 1000L - 1;
		}
		long lookback = SessionReplay.IDLE_TIMEOUT_MILLIS;
		for (ActorRules.Stream stream : rules.streams()) {
			lookback = Math.max(lookback, Math.max(stream.graceSeconds() * 1000L, stream.keys().maxGraceMillis()));
		}
		return lookback;
	}
}
