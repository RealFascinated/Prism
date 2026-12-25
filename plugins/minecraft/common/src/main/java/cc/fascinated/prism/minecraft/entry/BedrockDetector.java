package cc.fascinated.prism.minecraft.entry;

import cc.fascinated.prism.minecraft.platform.PluginLog;
import java.util.UUID;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.geyser.api.GeyserApi;

/**
 * Binds the Bedrock bridge installed on this server or proxy. The bridge classes are only linked from the nested holders,
 * which the JVM loads when a lookup runs, so a deployment without Floodgate or Geyser never touches their APIs.
 */
public final class BedrockDetector {

	/**
	 * Chooses the bridge from the optional plugins the platform reports as loaded. Called once at startup, after the
	 * platform's optional dependencies have loaded.
	 *
	 * @param floodgatePresent whether the Floodgate plugin is loaded
	 * @param geyserPresent whether the local Geyser plugin is loaded
	 * @param log the console, for a bridge lookup that fails
	 * @return the detector for this deployment
	 */
	public static PlatformDetector create(boolean floodgatePresent, boolean geyserPresent, PluginLog log) {
		PlatformDetector.FloodgateLookup floodgate = floodgatePresent ? FloodgateBridge::isFloodgatePlayer : null;
		PlatformDetector.GeyserLookup geyser = geyserPresent ? GeyserBridge::isBedrockPlayer : null;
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
