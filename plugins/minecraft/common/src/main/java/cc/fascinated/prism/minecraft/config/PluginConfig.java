package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.client.ServerIdentity;

/**
 * The validated settings a server runs with. Only {@link PluginConfigLoader} creates one, so every value has passed
 * the rules.
 *
 * @param prismUrl the API base address: absolute http or https, without user name, query, fragment or trailing slash
 * @param apiKey the project's secret key
 * @param serverName the name shown in Prism, 1 to 64 printable characters
 * @param identity the installation's server ID
 * @param geoEnabled whether each player's country is estimated on entry
 * @param entryReporting when a Paper server reports entries itself
 * @param sessions how player activity and reconnects are counted; the defaults on platforms that do not accept them
 * @param collectors which server readings are sent and how often; the defaults on platforms that do not accept them
 */
public record PluginConfig(
	String prismUrl,
	String apiKey,
	String serverName,
	ServerIdentity identity,
	boolean geoEnabled,
	EntryReporting entryReporting,
	PluginSessions sessions,
	PluginCollectors collectors
) {

	/** When a Paper server reports player entries itself. Velocity always reports them. */
	public enum EntryReporting {
		AUTO,
		ON,
		OFF
	}

	/**
	 * Hides the secret key, so logging a configuration never leaks it.
	 *
	 * @return the settings with the key replaced by a placeholder
	 */
	@Override
	public String toString() {
		return "PluginConfig[prismUrl=" + prismUrl + ", identity=" + identity.id() + ", apiKey=redacted, geoEnabled=" + geoEnabled
			+ ", entryReporting=" + entryReporting + "]";
	}
}
