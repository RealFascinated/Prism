package cc.fascinated.prism.minecraft.entry;

import cc.fascinated.prism.minecraft.platform.PluginLog;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * Tells Java players from Bedrock players through the Bedrock bridge installed on this server.
 */
public final class PlatformDetector {

	private final Predicate<UUID> bedrockLookup;
	private final PluginLog log;
	private final AtomicBoolean failureReported = new AtomicBoolean();

	private PlatformDetector(Predicate<UUID> bedrockLookup, PluginLog log) {
		this.bedrockLookup = bedrockLookup;
		this.log = log;
	}

	/**
	 * Binds the installed integration once. Floodgate has authority when both bridges are installed.
	 *
	 * @param floodgate the Floodgate lookup, or null when Floodgate is absent
	 * @param geyser the local Geyser lookup, or null when Geyser is absent
	 * @param log receives one warning when a lookup fails for a reason other than a missing bridge
	 * @return the detector for this deployment
	 */
	public static PlatformDetector forDeployment(FloodgateLookup floodgate, GeyserLookup geyser, PluginLog log) {
		if (floodgate != null) {
			return new PlatformDetector(floodgate::isFloodgatePlayer, log);
		}
		if (geyser != null) {
			return new PlatformDetector(geyser::isBedrockPlayer, log);
		}
		return new PlatformDetector(playerId -> false, log);
	}

	/**
	 * Classifies the runtime UUID at accepted entry. A bridge whose classes cannot be linked is the normal absent case and
	 * leaves the platform out silently. Any other failure is logged once and also leaves the platform out, so a broken
	 * bridge never keeps a player from joining.
	 *
	 * @param playerId the player's exact runtime UUID
	 * @return java, bedrock, or null when the installed integration cannot answer
	 */
	public String detect(UUID playerId) {
		try {
			return bedrockLookup.test(playerId) ? "bedrock" : "java";
		} catch (LinkageError unavailable) {
			return null;
		} catch (RuntimeException failure) {
			if (failureReported.compareAndSet(false, true)) {
				log.warn("The Bedrock bridge failed to classify a player, so the platform is left out: " + failure);
			}
			return null;
		}
	}

	@FunctionalInterface
	public interface FloodgateLookup {

		boolean isFloodgatePlayer(UUID playerId);
	}

	@FunctionalInterface
	public interface GeyserLookup {

		boolean isBedrockPlayer(UUID playerId);
	}
}
