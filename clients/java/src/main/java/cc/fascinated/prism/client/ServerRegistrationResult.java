package cc.fascinated.prism.client;

import cc.fascinated.prism.client.delivery.DeliveryError;
import java.time.Instant;

/** The outcome of {@link PrismClient#registerServer(ServerRegistration)}. */
public sealed interface ServerRegistrationResult permits ServerRegistrationResult.Registered, ServerRegistrationResult.Failed {

	/**
	 * The server accepted the registration.
	 *
	 * @param identity the registered installation
	 * @param registeredAt when the server answered
	 */
	record Registered(ServerIdentity identity, Instant registeredAt) implements ServerRegistrationResult {
	}

	/**
	 * The registration did not go through.
	 *
	 * @param identity the installation that was not registered
	 * @param error the problem, without credentials
	 * @param problemCode the stable problem {@code code} the server replied with, sanitized and length-capped, or null
	 *                    when the reply had none
	 * @param problemDetail the problem {@code detail} the server replied with, sanitized and length-capped, or null
	 *                      when the reply had none
	 */
	record Failed(ServerIdentity identity, DeliveryError error, String problemCode, String problemDetail) implements ServerRegistrationResult {
	}
}
