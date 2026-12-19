package cc.fascinated.prism.client;

import java.util.Objects;
import java.util.UUID;

/**
 * What a server tells Prism about itself. The server must be registered again at startup, after a reload, after a name
 * change and about every five minutes.
 *
 * @param identity the installation's identifier
 * @param name the server's display name, not blank, at most 64 characters
 * @param software the server software, not blank, at most 32 characters
 * @param pluginVersion the version of the reporting plugin, not blank, at most 64 characters
 * @param gameVersion the game version, at most 32 characters, or null when unknown
 * @param proxy the proxy this backend is reached through, or null when the server is not linked to one
 */
public record ServerRegistration(ServerIdentity identity, String name, String software, String pluginVersion, String gameVersion,
	Proxy proxy) {

	/**
	 * A trusted proxy link a backend reports: the proxy's server ID and the name that proxy routes the backend under.
	 *
	 * @param id the proxy's server ID
	 * @param backend the backend name the proxy uses, not blank, at most 64 characters
	 */
	public record Proxy(UUID id, String backend) {

		/**
		 * Checks the proxy link against the server's limits.
		 *
		 * @throws IllegalArgumentException when the backend is blank or too long
		 */
		public Proxy {
			Objects.requireNonNull(id, "id");
			requireText("backend", backend, IngestLimits.MAX_PROXY_BACKEND_LENGTH);
		}
	}

	/**
	 * Checks every field against the server's limits.
	 *
	 * @throws IllegalArgumentException when a required text is blank or a text is too long
	 */
	public ServerRegistration {
		Objects.requireNonNull(identity, "identity");
		requireText("name", name, IngestLimits.MAX_SERVER_NAME_LENGTH);
		requireText("software", software, IngestLimits.MAX_SERVER_SOFTWARE_LENGTH);
		requireText("pluginVersion", pluginVersion, IngestLimits.MAX_PLUGIN_VERSION_LENGTH);
		if (gameVersion != null) {
			requireText("gameVersion", gameVersion, IngestLimits.MAX_GAME_VERSION_LENGTH);
		}
	}

	private static void requireText(String fieldName, String value, int maxLength) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(fieldName + " must not be blank");
		}
		if (value.length() > maxLength) {
			throw new IllegalArgumentException(fieldName + " must be at most " + maxLength + " characters");
		}
	}
}
