package cc.fascinated.prism.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.support.PluginHarness;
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
		}, new PluginHarness.RecordingLog());

		assertEquals("bedrock", detector.detect(LINKED_PLAYER));
		assertEquals("bedrock", detector.detect(UNLINKED_PLAYER));
		assertEquals("java", detector.detect(JAVA_PLAYER));
	}

	@Test
	void localGeyserRecognizesBedrockUsingAJavaAccount() {
		PlatformDetector detector = PlatformDetector.forDeployment(null, LINKED_PLAYER::equals, new PluginHarness.RecordingLog());

		assertEquals("bedrock", detector.detect(LINKED_PLAYER));
		assertEquals("java", detector.detect(JAVA_PLAYER));
	}

	@Test
	void failedFloodgateLookupOmitsPlatformAndLogsOnce() {
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		PlatformDetector detector = PlatformDetector.forDeployment(playerId -> {
			throw new IllegalStateException("Floodgate API unavailable");
		}, playerId -> {
			throw new AssertionError("Floodgate owns classification");
		}, log);

		assertNull(detector.detect(LINKED_PLAYER));
		assertNull(detector.detect(JAVA_PLAYER));
		assertEquals(1, log.warnings.size());
	}

	@Test
	void unavailableGeyserApiOmitsPlatformSilently() {
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		PlatformDetector detector = PlatformDetector.forDeployment(null, playerId -> {
			throw new NoClassDefFoundError("Geyser API unavailable");
		}, log);

		assertNull(detector.detect(LINKED_PLAYER));
		assertTrue(log.warnings.isEmpty());
	}
}
