package cc.fascinated.prism.client;

import java.util.Objects;

/**
 * What a server tells Prism about itself. The server must be registered again at startup, after a reload, after a name
 * change and about every five minutes.
 *
 * @param identity the installation's identifier
 * @param name the server's display name, not blank, at most 64 characters
 * @param software the server software, not blank, at most 32 characters
 * @param pluginVersion the version of the reporting plugin, not blank, at most 64 characters
 * @param gameVersion the game version, at most 32 characters, or null when unknown
 */
public record ServerRegistration(ServerIdentity identity, String name, String software, String pluginVersion, String gameVersion) {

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
