package cc.fascinated.prism.client.delivery;

/**
 * Receives every change of the connection state. Listeners run on a thread of their own, one call at a time, so a slow
 * or throwing listener never delays delivery.
 */
@FunctionalInterface
public interface ConnectionHealthListener {

	/**
	 * Called after the state changed.
	 *
	 * @param health the health after the change
	 */
	void onChange(ConnectionHealth health);
}
