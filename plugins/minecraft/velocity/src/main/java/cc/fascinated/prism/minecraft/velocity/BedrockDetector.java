package cc.fascinated.prism.minecraft.velocity;

import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import com.velocitypowered.api.plugin.PluginManager;
import java.util.UUID;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.geyser.api.GeyserApi;

/**
 * Binds the Bedrock bridge installed on this proxy. The bridge classes are only linked from the nested holders, which
 * the JVM loads when a lookup runs, so a proxy without Floodgate or Geyser never touches their APIs.
 */
final class BedrockDetector {

	/**
	 * Chooses the bridge from the plugins this proxy has loaded. Called once at proxy initialization, after the optional
	 * dependencies load.
	 *
	 * @param plugins the proxy's plugin manager
	 * @param log the console, for a bridge lookup that fails
	 * @return the detector for this proxy's deployment
	 */
	static PlatformDetector create(PluginManager plugins, PluginLog log) {
		PlatformDetector.FloodgateLookup floodgate = plugins.getPlugin("floodgate").isPresent()
			? FloodgateBridge::isFloodgatePlayer : null;
		PlatformDetector.GeyserLookup geyser = plugins.getPlugin("geyser").isPresent()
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
