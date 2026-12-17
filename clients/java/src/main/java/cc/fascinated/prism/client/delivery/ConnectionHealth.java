package cc.fascinated.prism.client.delivery;

import java.time.Instant;

/**
 * The connection state at one moment, with the history that explains it.
 *
 * @param state the current state
 * @param changedAt when the state last changed, or null for {@link ConnectionState#NOT_CONFIGURED}
 * @param lastSuccessAt when the server last accepted a batch, or null if never
 * @param lastError the last problem seen, or null if never; kept after recovery
 * @param nextAttemptAt when the client next tries the server during a fault, or null when no fault is waiting
 */
public record ConnectionHealth(
	ConnectionState state,
	Instant changedAt,
	Instant lastSuccessAt,
	DeliveryError lastError,
	Instant nextAttemptAt) {

	/**
	 * The health to show before any client exists, for an integration whose configuration is missing.
	 *
	 * @return the not configured snapshot
	 */
	public static ConnectionHealth notConfigured() {
		return new ConnectionHealth(ConnectionState.NOT_CONFIGURED, null, null, null, null);
	}
}
