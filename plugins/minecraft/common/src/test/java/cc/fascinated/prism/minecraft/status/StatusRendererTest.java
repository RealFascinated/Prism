package cc.fascinated.prism.minecraft.status;

import cc.fascinated.prism.client.delivery.ConnectionState;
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

	@Test
	void testDeletedServerShowsTheStateAndHowToAddItAgain() {
		harness.rejectNextRegistrationsWith(ConnectionState.SERVER_DELETED);
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));

		Assertions.assertTrue(lines().contains("Problem: This server was deleted in Prism. Remove its server ID line from the config to add it again as a new server."));
	}

	private List<String> lines() {
		return StatusRenderer.render(harness.runtime.status()).stream()
			.map(PlainTextComponentSerializer.plainText()::serialize)
			.toList();
	}
}
