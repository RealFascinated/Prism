package cc.fascinated.prism.minecraft.status;

import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.client.delivery.DeliveryCounts;
import cc.fascinated.prism.client.delivery.DeliveryError;
import cc.fascinated.prism.client.PrismError;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.message.MessageColors;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class StatusRendererTest {

	private static final Instant NOW = Instant.parse("2026-01-01T00:00:17Z");

	private PluginHarness harness;

	@BeforeEach
	void setUp() {
		harness = new PluginHarness();
	}

	@Test
	void testWaitingForFirstSendUntilAnAcceptedSendProvesHealth() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));

		Assertions.assertTrue(lines().contains("  State: Waiting for first send"));

		harness.last().lastSuccessAt = Instant.parse("2026-01-01T00:00:05Z");

		Assertions.assertTrue(lines().contains("  State: Exporting"));
		Assertions.assertTrue(lines().contains("  Last success: 12s ago"));
		Assertions.assertTrue(lines().contains("  Registration: Registered 17s ago"));
	}

	@Test
	void testDeletedServerShowsTheStateAndHowToAddItAgain() {
		harness.rejectNextRegistrationsWith(ConnectionState.SERVER_DELETED);
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));

		Assertions.assertTrue(lines().contains(
			"⚠ This server was deleted in Prism. Remove its server ID line from the config to add it again as a new server."));
	}

	@Test
	void testLastErrorShowsTheBackendMessageAfterTheRelativeTime() {
		Instant occurredAt = Instant.parse("2026-01-01T00:00:05Z");
		DeliveryError error = new DeliveryError(PrismError.Reason.POINT_REJECTED, 400,
			"point 'network.join' rejected: invalid_actor_context: actor is required", occurredAt);
		ConnectionHealth health = new ConnectionHealth(ConnectionState.OK, null, null, error, null);
		PluginStatus status = new PluginStatus(true, List.of(), null, null, "Survival", "Paper", "0.1.1", null, health, null, 0, PluginActivity.NONE);

		List<String> rendered = StatusRenderer.render(status, NOW).stream()
			.map(PlainTextComponentSerializer.plainText()::serialize)
			.toList();

		Assertions.assertTrue(rendered.contains("  Last error: 12s ago · point 'network.join' rejected: invalid_actor_context: actor is required"));
	}

	@Test
	void testPaletteMarksDroppedRedRegisteredGreenAndKeepsThePrefixOnTheHeaderOnce() {
		Instant registeredAt = Instant.parse("2026-01-01T00:00:00Z");
		Instant successAt = Instant.parse("2026-01-01T00:00:05Z");
		DeliveryCounts zero = new DeliveryCounts(0, 0);
		DeliveryStats delivery = new DeliveryStats(zero, zero, zero, zero, zero, zero, new DeliveryCounts(5, 0),
			0, successAt, null, null, "v1");
		ConnectionHealth health = new ConnectionHealth(ConnectionState.OK, null, successAt, null, null);
		PluginStatus status = new PluginStatus(true, List.of(), registeredAt, null, "Survival", "Paper", "0.1.1", null,
			health, delivery, 0, PluginActivity.NONE);

		List<Component> rendered = StatusRenderer.render(status, NOW);
		List<TextComponent> texts = new ArrayList<>();
		rendered.forEach((line) -> collectTexts(line, texts));

		Assertions.assertEquals(1, texts.stream().filter((text) -> text.content().equals("Prism")).count());
		Assertions.assertTrue(PlainTextComponentSerializer.plainText().serialize(rendered.getFirst()).startsWith("Prism » Status"));
		TextComponent dropped = texts.stream().filter((text) -> text.content().contains("dropped 5")).findFirst().orElseThrow();
		Assertions.assertEquals(MessageColors.ERROR, dropped.color());
		TextComponent registered = texts.stream().filter((text) -> text.content().startsWith("Registered ")).findFirst().orElseThrow();
		Assertions.assertEquals(MessageColors.SUCCESS, registered.color());
		TextComponent successTime = texts.stream().filter((text) -> text.content().equals("12s ago")).findFirst().orElseThrow();
		Assertions.assertEquals("2026-01-01T00:00:05Z", PlainTextComponentSerializer.plainText().serialize(
			successTime.hoverEvent() instanceof net.kyori.adventure.text.event.HoverEvent<?> hover
				? (Component) hover.value() : Component.empty()));
	}

	private static void collectTexts(Component component, List<TextComponent> texts) {
		if (component instanceof TextComponent text) {
			texts.add(text);
		}
		for (Component child : component.children()) {
			collectTexts(child, texts);
		}
	}

	private List<String> lines() {
		return StatusRenderer.render(harness.runtime.status(), NOW).stream()
			.map(PlainTextComponentSerializer.plainText()::serialize)
			.toList();
	}
}
