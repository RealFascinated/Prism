package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import java.util.UUID;
import org.bukkit.plugin.PluginManager;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.geyser.api.GeyserApi;

/**
 * Binds the Bedrock bridge installed on this server. The bridge classes are only linked from the nested holders, which
 * the JVM loads when a lookup runs, so a server without Floodgate or Geyser never touches their APIs.
 */
final class BedrockDetector {

	/**
	 * Chooses the bridge from the plugins this server has loaded. Called once at enable, after the soft dependencies load.
	 *
	 * @param plugins the server's plugin manager
	 * @param log the console, for a bridge lookup that fails
	 * @return the detector for this server's deployment
	 */
	static PlatformDetector create(PluginManager plugins, PluginLog log) {
		PlatformDetector.FloodgateLookup floodgate = plugins.getPlugin("floodgate") != null
			? FloodgateBridge::isFloodgatePlayer : null;
		PlatformDetector.GeyserLookup geyser = plugins.getPlugin("Geyser-Spigot") != null
			? GeyserBridge::isBedrockPlayer : null;
		return PlatformDetector.forDeployment(floodgate, geyser, log);
	}

	private static final class FloodgateBridge {

		static boolean isFloodgatePlayer(UUID playerId) {
			return FloodgateApi.getInstance().isFloodgatePlayer(playerId);
		}
	}

	private static final class GeyserBridge {

		static boolean isBedrockPlayer(UUID playerId) {
			return GeyserApi.api().isBedrockPlayer(playerId);
		}
	}
}
