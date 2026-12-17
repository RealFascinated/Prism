package cc.fascinated.prism.client;

import java.util.Objects;
import java.util.UUID;

/**
 * The identifier of one server installation. The plugin generates it once and keeps it, so every registration and
 * every event of that installation refers to the same server.
 *
 * @param id a UUIDv7
 */
public record ServerIdentity(UUID id) {

	/**
	 * Checks the identifier.
	 *
	 * @throws IllegalArgumentException when the identifier is not a UUIDv7
	 */
	public ServerIdentity {
		Objects.requireNonNull(id, "id");
		if (id.version() != 7) {
			throw new IllegalArgumentException("server id must be a UUIDv7");
		}
	}

	/**
	 * Creates the identity of a new installation.
	 *
	 * @return a new identity with a random UUIDv7
	 */
	public static ServerIdentity generate() {
		return new ServerIdentity(UuidV7.generate());
	}
}
