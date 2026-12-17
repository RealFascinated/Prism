package cc.fascinated.prism.minecraft.command;

import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.exception.ArgumentParseException;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.internal.CommandRegistrationHandler;
import org.incendo.cloud.suggestion.Suggestion;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class PrismCommandsTest {

	private PluginHarness harness;
	private CommandManager<PluginHarness.RecordingSender> manager;

	@BeforeEach
	void setUp() {
		harness = new PluginHarness();
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));
		manager = new CommandManager<>(ExecutionCoordinator.simpleCoordinator(), CommandRegistrationHandler.nullCommandRegistrationHandler()) {
			@Override
			public boolean hasPermission(PluginHarness.RecordingSender sender, String permission) {
				return sender.hasPermission(permission);
			}
		};
		PrismCommands.register(manager, "prism", harness.runtime, () -> {});
	}

	@Test
	void testStatusAndInfoAreSynonymsForEveryone() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();
		PluginHarness.RecordingSender infoSender = PluginHarness.RecordingSender.player();

		execute(player, "prism status");
		execute(infoSender, "prism info");

		Assertions.assertFalse(player.replies.isEmpty());
		Assertions.assertEquals(player.replies, infoSender.replies);
		Assertions.assertEquals("Prism 0.1.0 on Paper, API v1", player.replies.get(0));
	}

	@Test
	void testPlayerCannotReloadAndNothingIsReloaded() throws InterruptedException {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		execute(player, "prism reload");
		harness.scheduler.drainAsync();

		Assertions.assertEquals(List.of("You do not have permission to reload Prism."), player.replies);
		Assertions.assertEquals(1, harness.destinations.size());
		Assertions.assertFalse(harness.destinations.get(0).closed);
	}

	@Test
	void testAdminReloadRepliesOnceTheSwapIsDone() {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		harness.configFile.replaceText(PluginHarness.configText("Lobby", PluginHarness.SERVER_ID));

		execute(admin, "prism reload");
		awaitReply(admin, "Players tracked");

		Assertions.assertEquals("Prism configuration reloaded.", admin.replies.get(0));
		Assertions.assertTrue(admin.replies.contains("Server: Lobby"));
		Assertions.assertEquals(1, harness.destinations.size());
	}

	@Test
	void testConsoleCanReload() {
		PluginHarness.RecordingSender console = PluginHarness.RecordingSender.console();

		execute(console, "prism reload");
		awaitReply(console, "Players tracked");

		Assertions.assertEquals("Prism configuration reloaded.", console.replies.get(0));
	}

	@Test
	void testPlayerNeverSeesReloadSuggested() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		Assertions.assertEquals(List.of("status", "info"), suggest(player, "prism "));
		Assertions.assertEquals(List.of(), suggest(player, "prism r"));
	}

	@Test
	void testAdminSeesReloadSuggested() {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		Assertions.assertEquals(List.of("reload"), suggest(admin, "prism r"));
		Assertions.assertEquals(List.of("status", "info", "reload"), suggest(admin, "prism "));
	}

	@Test
	void testNoSuggestionsAfterTheSubcommand() {
		PluginHarness.RecordingSender console = PluginHarness.RecordingSender.console();

		Assertions.assertEquals(List.of(), suggest(console, "prism status "));
	}

	@Test
	void testUnknownSubcommandShowsUsageForTheSender() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		CompletionException failure = Assertions.assertThrows(CompletionException.class, () -> execute(player, "prism nope"));
		Assertions.assertInstanceOf(ArgumentParseException.class, failure.getCause());
		execute(admin, "prism");

		Assertions.assertEquals(List.of("Usage: /prism status"), player.replies);
		Assertions.assertEquals(List.of("Usage: /prism status|reload"), admin.replies);
	}

	@Test
	void testReloadWithMissingKeyReportsTheSettingToTheAdmin() {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		harness.configFile.replaceText(PluginHarness.configText("Survival", PluginHarness.SERVER_ID, ""));

		execute(admin, "prism reload");
		awaitReply(admin, "Problem:");

		Assertions.assertTrue(admin.replies.contains("Problem: Enter the secret key for this project. (prism.api-key)"));
	}

	private void execute(PluginHarness.RecordingSender sender, String input) {
		manager.commandExecutor().executeCommand(sender, input).join();
	}

	private List<String> suggest(PluginHarness.RecordingSender sender, String input) {
		return manager.suggestionFactory().suggestImmediately(sender, input).list().stream().map(Suggestion::suggestion).toList();
	}

	private static void awaitReply(PluginHarness.RecordingSender sender, String lastLinePrefix) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (sender.replies.stream().noneMatch((line) -> line.startsWith(lastLinePrefix)) && System.nanoTime() < deadline) {
			Thread.onSpinWait();
		}
	}
}
