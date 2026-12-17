package cc.fascinated.prism.minecraft.destination;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.ServerRegistrationResult;
import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.client.lifecycle.ActivitySource;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The Prism connection a runtime sends through. {@link PrismClientDestination} is the production implementation; the
 * runtime tests substitute their own.
 */
public interface PrismDestination {

	/**
	 * Registers the server once. The caller decides when to try again.
	 *
	 * @param registration the server's identity and details
	 * @return the outcome, completed when the server answered or the request failed
	 */
	CompletableFuture<ServerRegistrationResult> registerServer(ServerRegistration registration);

	/**
	 * Queues a point for sending.
	 *
	 * @param point the point to record
	 * @return true when the point was queued
	 */
	boolean queuePoint(Point point);

	/**
	 * Queues a point together with a player's address for the country lookup.
	 *
	 * @param point the point to record
	 * @param clientIp the player's address
	 * @return true when the point was queued
	 */
	boolean queuePointWithClientIp(Point point, ClientIp clientIp);

	/**
	 * Returns what the client currently knows about its connection to Prism.
	 *
	 * @return the connection state, never null
	 */
	ConnectionHealth health();

	/**
	 * Returns the delivery figures of this connection.
	 *
	 * @return an immutable snapshot, never null
	 */
	DeliveryStats deliveryStats();

	/**
	 * Sends what is queued and stops the client.
	 *
	 * @return completed when the client has stopped
	 */
	CompletableFuture<Void> closeAsync();

	/**
	 * Opens the lifecycle that reports one kind of player on this connection: joins, heartbeats and quits.
	 *
	 * @param options the event names, protected context and timings
	 * @param activitySource measures each player's active time
	 * @return the lifecycle, already running its heartbeats
	 */
	ActorLifecycle lifecycle(LifecycleOptions options, ActivitySource activitySource);

	/**
	 * Queues a full trait snapshot of one actor.
	 *
	 * @param actor the actor the snapshot describes
	 * @param traits the complete flat snapshot
	 * @return true when the snapshot was queued
	 */
	boolean traits(Actor actor, Map<String, Object> traits);
}
