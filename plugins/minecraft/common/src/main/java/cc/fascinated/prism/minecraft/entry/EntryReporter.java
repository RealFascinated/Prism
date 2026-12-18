package cc.fascinated.prism.minecraft.entry;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.EventSink;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The only builder of {@code network.join}, so every platform sends the same entry. A connection is reported once:
 * a second call for it is dropped even when the first send failed, so no entry is ever resent.
 */
public final class EntryReporter {

	private static final String EVENT_NAME = "network.join";
	private static final String ACTOR_KIND = "player";
	private static final Set<String> PLATFORMS = Set.of("java", "bedrock");

	private final Set<UUID> reportedConnections = ConcurrentHashMap.newKeySet();

	/**
	 * Queues the entry of a connection that has not been reported yet. The player's address is attached only when
	 * geo is enabled, and only the address travels with the event body.
	 *
	 * @param destination the connection to queue through
	 * @param geoEnabled whether the address may be sent for the country lookup
	 * @param join the accepted connection
	 * @return true when the entry was queued, false when the connection was already reported or the queue refused it
	 */
	public boolean report(PrismDestination destination, boolean geoEnabled, EntryJoin join) {
		return report(geoEnabled, join, (point, address) -> address == null
			? destination.queuePoint(point) : destination.queuePointWithClientIp(point, address));
	}

	public boolean report(ActorLifecycle lifecycle, boolean geoEnabled, EntryJoin join) {
		return report(geoEnabled, join, (point, address) -> lifecycle.join(point.actor(), point.properties(), address));
	}

	private boolean report(boolean geoEnabled, EntryJoin join, EventSink sink) {
		if (!reportedConnections.add(join.connectionId())) {
			return false;
		}
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("layer", join.layer().name().toLowerCase(Locale.ROOT));
		properties.put(ActorLifecycle.PLAYER_UUID_KEY, join.playerUuid().toString());
		properties.put("player_name", join.playerName());
		properties.put("rejoin_grace_ms", join.rejoinGraceMillis());
		if (join.toServer() != null) {
			properties.put("to_server", join.toServer());
		}
		String host = EntryHostNormalizer.normalize(join.host());
		if (host != null) {
			properties.put("join_host", host);
		}
		if (join.platform() != null && PLATFORMS.contains(join.platform())) {
			properties.put("platform", join.platform());
		}
		if (join.protocolVersion().isPresent() && join.protocolVersion().getAsInt() > 0) {
			properties.put("version", join.protocolVersion().getAsInt());
		}
		if (join.clientBrand() != null) {
			properties.put("client_brand", join.clientBrand());
		}
		Point point = new Point(EVENT_NAME, null, properties, new Actor(ACTOR_KIND, join.playerUuid().toString()));
		return sink.queue(point, geoEnabled ? join.clientAddress() : null);
	}

	/**
	 * Forgets a connection that has closed, which keeps the reported set limited to open connections.
	 *
	 * @param connectionId the connection that closed
	 */
	public void forgetConnection(UUID connectionId) {
		reportedConnections.remove(connectionId);
	}
}
