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
	void testClonedConfigShowsNotExportingAndTheProblem() {
		harness.rejectNextRegistrationsWith(ConnectionState.OK);
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));

		Assertions.assertTrue(lines().contains("State: Not exporting"));
		Assertions.assertTrue(lines().stream().anyMatch((line) -> line.startsWith("Problem: Prism refused the server registration.")));
	}

	@Test
	void testEveryDeliveryFigureIsShown() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));

		Assertions.assertTrue(lines().contains("Events: sent 0, queued 0, in flight 0, dropped 0"));
		Assertions.assertTrue(lines().contains("Metrics: sent 0, queued 0, in flight 0, dropped 0"));
		Assertions.assertTrue(lines().contains("Players tracked: 0"));
	}

	@Test
	void testSetupNoticeIsListedAsAProblem() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));
		harness.runtime.setSetupNotice(new PluginFault(PluginFault.Kind.SETUP, null, "Add the Prism proxy reporter."));

		Assertions.assertTrue(lines().contains("Problem: Add the Prism proxy reporter."));
	}

	@Test
	void testUnusableNameIsSaidSoInsteadOfShowingNothing() {
		harness.start(PluginHarness.configText("N".repeat(65), PluginHarness.SERVER_ID));

		Assertions.assertTrue(lines().contains("Server: not usable, see problems"));
		Assertions.assertTrue(lines().stream().anyMatch((line) -> line.startsWith("Problem: Use 1 to 64 printable characters")));
	}

	private List<String> lines() {
		return StatusRenderer.render(harness.runtime.status()).stream()
			.map(PlainTextComponentSerializer.plainText()::serialize)
			.toList();
	}
}
