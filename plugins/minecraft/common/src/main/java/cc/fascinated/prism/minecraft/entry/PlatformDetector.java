package cc.fascinated.prism.minecraft.entry;

import java.util.UUID;
import java.util.function.Predicate;

public final class PlatformDetector {

	private final Predicate<UUID> bedrockLookup;

	private PlatformDetector(Predicate<UUID> bedrockLookup) {
		this.bedrockLookup = bedrockLookup;
	}

	/**
	 * Binds the installed integration once. Floodgate has authority when both bridges are installed.
	 *
	 * @param floodgate the Floodgate lookup, or null when Floodgate is absent
	 * @param geyser the local Geyser lookup, or null when Geyser is absent
	 * @return the detector for this deployment
	 */
	public static PlatformDetector forDeployment(FloodgateLookup floodgate, GeyserLookup geyser) {
		if (floodgate != null) {
			return new PlatformDetector(floodgate::isFloodgatePlayer);
		}
		if (geyser != null) {
			return new PlatformDetector(geyser::isBedrockPlayer);
		}
		return new PlatformDetector(playerId -> false);
	}

	/**
	 * Classifies the runtime UUID at accepted entry.
	 *
	 * @param playerId the player's exact runtime UUID
	 * @return java, bedrock, or null when the installed integration cannot answer
	 */
	public String detect(UUID playerId) {
		try {
			return bedrockLookup.test(playerId) ? "bedrock" : "java";
		} catch (RuntimeException | LinkageError unavailable) {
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
