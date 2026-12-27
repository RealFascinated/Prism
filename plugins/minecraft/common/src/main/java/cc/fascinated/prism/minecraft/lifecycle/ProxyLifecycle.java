package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.entry.EntryReporter;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Owns the proxy's network lifecycle. It outlives connections and sends through whichever one is current, so a reload
 * never ends a player's session. The runtime serializes joins, switches and quits; the heartbeat thread sends presence.
 */
final class ProxyLifecycle {

	private static final String LAYER_KEY = "layer";
	private static final String LAYER_VALUE = "proxy";
	private static final Map<String, Object> CONTEXT = Map.of(LAYER_KEY, LAYER_VALUE);
	private static final String QUIT = "network.quit";

	private final Supplier<PrismDestination> destination;
	private final ActorLifecycle lifecycle;
	private final Map<Actor, Visit> visits = new HashMap<>();

	ProxyLifecycle(Supplier<PrismDestination> destination, Duration rejoinGrace) {
		this.destination = destination;
		LifecycleOptions options = new LifecycleOptions(
			"network.join", "network.heartbeat", QUIT, CONTEXT, PluginRuntime.HEARTBEAT_INTERVAL, rejoinGrace, true,
			(actor) -> Map.of());
		lifecycle = new ActorLifecycle(this::queueLifecyclePoint, options, null, System::nanoTime);
	}

	void join(EntryReporter reporter, boolean geoEnabled, EntryJoin join) {
		Actor actor = actorOf(join.playerUuid());
		Visit previous = visits.get(actor);
		if (previous != null) {
			if (previous.connectionId().equals(join.connectionId())) {
				return;
			}
			lifecycle.quit(actor, "conflicting_login");
			visits.remove(actor);
		}
		if (reporter.report(lifecycle, geoEnabled, join)) {
			Visit visit = new Visit(join.connectionId(), join.toServer(), TraitSnapshots.withPlayerIdentity(join.playerName(),
				join.playerUuid(), LAYER_VALUE, Map.of()));
			visits.put(actor, visit);
			sendTraits(actor, visit);
		}
	}

	void switchServer(UUID playerUuid, UUID connectionId, String playerName, String fromServer, String toServer) {
		Actor actor = actorOf(playerUuid);
		Visit visit = visits.get(actor);
		if (visit == null || !visit.connectionId().equals(connectionId)) {
			return;
		}
		queuePoint(new Point("network.switch", null, Map.of(
			LAYER_KEY, LAYER_VALUE, ActorLifecycle.PLAYER_UUID_KEY, playerUuid.toString(), "player_name", playerName, "from_server", fromServer, "to_server", toServer), actor), null);
		visits.put(actor, new Visit(connectionId, toServer, visit.traits()));
	}

	void quit(UUID playerUuid, UUID connectionId, String reason) {
		Actor actor = actorOf(playerUuid);
		Visit visit = visits.get(actor);
		if (visit != null && visit.connectionId().equals(connectionId)) {
			lifecycle.quit(actor, reason);
			visits.remove(actor);
		}
	}

	void shutdown() {
		for (Actor actor : visits.keySet()) {
			lifecycle.quit(actor, "proxy_shutdown");
		}
		close();
	}

	/** Sends every visitor's traits again, for a connection that has not received them. */
	void resendTraits() {
		visits.forEach(this::sendTraits);
	}

	/** Stops the heartbeats without sending a quit. */
	void close() {
		visits.clear();
		lifecycle.close();
	}

	private boolean queueLifecyclePoint(Point point, ClientIp clientIp) {
		if (point.name().equals(QUIT)) {
			Visit visit = visits.get(point.actor());
			if (visit == null) {
				return false;
			}
			Map<String, Object> properties = new LinkedHashMap<>(point.properties());
			properties.put("from_server", visit.backendName());
			return queuePoint(new Point(QUIT, point.value(), properties, point.actor()), null);
		}
		return queuePoint(point, clientIp);
	}

	private boolean queuePoint(Point point, ClientIp clientIp) {
		PrismDestination current = destination.get();
		if (current == null) {
			return false;
		}
		return clientIp == null ? current.queuePoint(point) : current.queuePointWithClientIp(point, clientIp);
	}

	private void sendTraits(Actor actor, Visit visit) {
		PrismDestination current = destination.get();
		if (current != null) {
			current.traits(actor, visit.traits());
		}
	}

	private static Actor actorOf(UUID playerUuid) {
		return new Actor("player", playerUuid.toString());
	}

	private record Visit(UUID connectionId, String backendName, Map<String, Object> traits) {
	}
}
