package cc.fascinated.prism.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class PlatformDetectorTest {

	private static final UUID LINKED_PLAYER = UUID.fromString("1d94a3e8-515d-45d6-bff9-5e51036f885a");
	private static final UUID UNLINKED_PLAYER = UUID.fromString("00000000-0000-0000-0009-010203040506");
	private static final UUID JAVA_PLAYER = UUID.fromString("6b6ec470-3f65-46eb-99f6-ef77b038a14e");

	@Test
	void floodgateClassifiesLinkedAndUnlinkedRuntimeIdsWithoutConsultingGeyser() {
		Set<UUID> bedrockPlayers = Set.of(LINKED_PLAYER, UNLINKED_PLAYER);
		PlatformDetector detector = PlatformDetector.forDeployment(bedrockPlayers::contains, playerId -> {
			throw new AssertionError("Floodgate owns classification");
		});

		assertEquals("bedrock", detector.detect(LINKED_PLAYER));
		assertEquals("bedrock", detector.detect(UNLINKED_PLAYER));
		assertEquals("java", detector.detect(JAVA_PLAYER));
	}

	@Test
	void localGeyserRecognizesBedrockUsingAJavaAccount() {
		PlatformDetector detector = PlatformDetector.forDeployment(null, LINKED_PLAYER::equals);

		assertEquals("bedrock", detector.detect(LINKED_PLAYER));
		assertEquals("java", detector.detect(JAVA_PLAYER));
	}

	@Test
	void noLocalBridgeReportsJavaIncludingStandaloneGeyserWithJavaAuthentication() {
		PlatformDetector detector = PlatformDetector.forDeployment(null, null);

		assertEquals("java", detector.detect(JAVA_PLAYER));
		assertEquals("java", detector.detect(LINKED_PLAYER));
	}

	@Test
	void failedFloodgateLookupDoesNotConsultGeyser() {
		PlatformDetector detector = PlatformDetector.forDeployment(playerId -> {
			throw new IllegalStateException("Floodgate API unavailable");
		}, playerId -> {
			throw new AssertionError("Floodgate owns classification");
		});

		assertNull(detector.detect(LINKED_PLAYER));
	}

	@Test
	void unavailableGeyserApiOmitsPlatform() {
		PlatformDetector detector = PlatformDetector.forDeployment(null, playerId -> {
			throw new NoClassDefFoundError("Geyser API unavailable");
		});

		assertNull(detector.detect(LINKED_PLAYER));
	}
}
