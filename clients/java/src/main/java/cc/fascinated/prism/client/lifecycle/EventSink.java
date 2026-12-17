package cc.fascinated.prism.client.lifecycle;

import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;

/**
 * Where a lifecycle sends its events, normally {@link cc.fascinated.prism.client.PrismClient}.
 */
@FunctionalInterface
public interface EventSink {

	/**
	 * Queues one event and never throws.
	 *
	 * @param point the event
	 * @param clientIp the player's address for a join that carries one, otherwise null
	 * @return true when the event was queued
	 */
	boolean queue(Point point, ClientIp clientIp);
}
