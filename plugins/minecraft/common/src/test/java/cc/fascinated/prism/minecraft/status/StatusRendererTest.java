package cc.fascinated.prism.minecraft.status;

import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.time.Instant;
import java.util.List;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class StatusRendererTest {

	private PluginHarness harness;

	@BeforeEach
	void setUp() {
		harness = new PluginHarness();
	}

	@Test
	void testWaitingForFirstSendUntilAnAcceptedSendProvesHealth() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));

		Assertions.assertTrue(lines().contains("State: Waiting for first send"));

		harness.last().lastSuccessAt = Instant.parse("2026-01-01T00:00:05Z");

		Assertions.assertTrue(lines().contains("State: Healthy"));
		Assertions.assertTrue(lines().contains("Last success: 2026-01-01T00:00:05Z"));
	}

	private List<String> lines() {
		return StatusRenderer.render(harness.runtime.status()).stream()
			.map(PlainTextComponentSerializer.plainText()::serialize)
			.toList();
	}
}
