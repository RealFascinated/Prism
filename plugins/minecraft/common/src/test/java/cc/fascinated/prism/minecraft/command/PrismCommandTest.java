package cc.fascinated.prism.minecraft.command;

import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class PrismCommandTest {

	private PluginHarness harness;
	private PrismCommand command;

	@BeforeEach
	void setUp() {
		harness = new PluginHarness();
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));
		command = new PrismCommand(harness.runtime);
	}

	@Test
	void testStatusAndInfoAreSynonymsForEveryone() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();
		PluginHarness.RecordingSender infoSender = PluginHarness.RecordingSender.player();

		command.execute(player, new String[] {"status"});
		command.execute(infoSender, new String[] {"info"});

		Assertions.assertFalse(player.replies.isEmpty());
		Assertions.assertEquals(player.replies, infoSender.replies);
		Assertions.assertEquals("Prism 0.1.0 on Paper, API v1", player.replies.get(0));
	}

	@Test
	void testPlayerCannotReloadAndNothingIsReloaded() throws InterruptedException {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		command.execute(player, new String[] {"reload"});
		harness.scheduler.drainAsync();

		Assertions.assertEquals(List.of("You do not have permission to reload Prism."), player.replies);
		Assertions.assertEquals(1, harness.destinations.size());
		Assertions.assertFalse(harness.destinations.get(0).closed);
	}

	@Test
	void testAdminReloadRepliesOnceTheSwapIsDone() {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		harness.configFile.replaceText(PluginHarness.configText("Lobby", PluginHarness.SERVER_ID));

		command.execute(admin, new String[] {"reload"});
		awaitReply(admin, "Players tracked");

		Assertions.assertEquals("Prism configuration reloaded.", admin.replies.get(0));
		Assertions.assertTrue(admin.replies.contains("Server: Lobby"));
		Assertions.assertEquals(1, harness.destinations.size());
	}

	@Test
	void testConsoleCanReload() {
		PluginHarness.RecordingSender console = PluginHarness.RecordingSender.console();

		command.execute(console, new String[] {"reload"});
		awaitReply(console, "Players tracked");

		Assertions.assertEquals("Prism configuration reloaded.", console.replies.get(0));
	}

	@Test
	void testPlayerNeverSeesReloadSuggested() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		Assertions.assertEquals(List.of("status", "info"), command.suggest(player, new String[0]));
		Assertions.assertEquals(List.of(), command.suggest(player, new String[] {"r"}));
	}

	@Test
	void testAdminSeesReloadSuggested() {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		Assertions.assertEquals(List.of("reload"), command.suggest(admin, new String[] {"r"}));
		Assertions.assertEquals(List.of("status", "info", "reload"), command.suggest(admin, new String[0]));
	}

	@Test
	void testNoSuggestionsAfterTheSubcommand() {
		PluginHarness.RecordingSender console = PluginHarness.RecordingSender.console();

		Assertions.assertEquals(List.of(), command.suggest(console, new String[] {"status", ""}));
	}

	@Test
	void testUnknownSubcommandShowsUsageForTheSender() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		command.execute(player, new String[] {"nope"});
		command.execute(admin, new String[0]);

		Assertions.assertEquals(List.of("Usage: /prism status"), player.replies);
		Assertions.assertEquals(List.of("Usage: /prism status|reload"), admin.replies);
	}

	@Test
	void testReloadWithMissingKeyReportsTheSettingToTheAdmin() {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		harness.configFile.replaceText(PluginHarness.configText("Survival", PluginHarness.SERVER_ID, ""));

		command.execute(admin, new String[] {"reload"});
		awaitReply(admin, "Problem:");

		Assertions.assertTrue(admin.replies.contains("Problem: Enter the secret key for this project. (prism.api-key)"));
	}

	private static void awaitReply(PluginHarness.RecordingSender sender, String lastLinePrefix) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (sender.replies.stream().noneMatch((line) -> line.startsWith(lastLinePrefix)) && System.nanoTime() < deadline) {
			Thread.onSpinWait();
		}
	}
}
