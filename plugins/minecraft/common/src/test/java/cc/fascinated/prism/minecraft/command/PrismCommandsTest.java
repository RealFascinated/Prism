package cc.fascinated.prism.minecraft.command;

import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.minecraft.config.ConfigLoad;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.config.PluginConfigEngine;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.internal.CommandRegistrationHandler;
import org.incendo.cloud.suggestion.Suggestion;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

final class PrismCommandsTest {

	private static final String NEW_KEY = "prism_sk_Q7x9Lm2Vb4Kp8Rt1";

	private PluginHarness harness;
	private CommandManager<PluginHarness.RecordingSender> manager;
	private volatile String reloadedServerName;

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
		PrismCommands.register(manager, "prism", harness.runtime, () -> reloadedServerName = harness.runtime.config().server.name);
	}

	@Test
	void testStatusIsAnsweredForEveryone() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		execute(player, "prism status");

		Assertions.assertFalse(player.replies.isEmpty());
	}

	@Test
	void testPlayerCannotReloadAndNothingIsReloaded() throws InterruptedException {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		execute(player, "prism reload");
		harness.scheduler.drainAsync();

		Assertions.assertEquals(List.of("Prism » ⚠ You do not have permission to reload Prism."), player.replies);
		Assertions.assertEquals(1, harness.destinations.size());
		Assertions.assertFalse(harness.destinations.get(0).closed);
	}

	@Test
	void testAdminReloadRepliesOnceTheSwapIsDone() throws InterruptedException {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		harness.configFile.replaceText(PluginHarness.configText("Lobby", PluginHarness.SERVER_ID));

		execute(admin, "prism reload");
		awaitReply(admin, "  Players tracked: ");

		Assertions.assertEquals("Prism » ✔ Configuration reloaded.", admin.replies.get(0));
	}

	@Test
	void regressionAfterReloadHookSeesTheReloadedConfig() throws InterruptedException {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		harness.configFile.replaceText(PluginHarness.configText("Lobby", PluginHarness.SERVER_ID));

		execute(admin, "prism reload");
		awaitReply(admin, "  Players tracked: ");

		Assertions.assertEquals("Lobby", reloadedServerName);
	}

	@Test
	void regressionFailedReloadRepliesWithAnError() throws InterruptedException {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		harness.openFailure = new IllegalStateException("connection could not be built");
		harness.configFile.replaceText(PluginHarness.configText("Survival", PluginHarness.SERVER_ID, "rotated-key-value"));

		execute(admin, "prism reload");
		awaitReply(admin, "Prism » ⚠ Configuration could not be reloaded.");

		Assertions.assertEquals(List.of("Prism » ⚠ Configuration could not be reloaded. Check the server log."), admin.replies);
	}

	@Test
	void testSuggestionsFollowPermission() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		Assertions.assertEquals(List.of("link", "status"), suggest(player, "prism "));
		Assertions.assertEquals(List.of(), suggest(player, "prism r"));
		Assertions.assertEquals(List.of("reload"), suggest(admin, "prism r"));
		Assertions.assertEquals(List.of("link", "status", "reload"), suggest(admin, "prism "));
	}

	@Test
	void testHelpListsOnlyPermittedCommandsWithDescriptions() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		execute(player, "prism");
		Assertions.assertEquals(List.of(
			"Prism » Commands",
			"/prism status - Shows Prism's delivery status."
		), player.replies);

		execute(admin, "prism");
		Assertions.assertEquals(List.of(
			"Prism » Commands",
			"/prism status - Shows Prism's delivery status.",
			"/prism reload - Reloads the configuration.",
			"/prism link <key> - Saves a secret key for this project and checks that Prism accepts it."
		), admin.replies);
	}

	@Test
	void testUnknownSubcommandShowsHelpScreen() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		manager.commandExecutor().executeCommand(player, "prism nonsense").exceptionally((failure) -> null).join();

		Assertions.assertEquals("Prism » Commands", player.replies.get(0));
		Assertions.assertTrue(player.replies.get(1).startsWith("/prism status - "), player.replies::toString);
	}

	static Stream<Arguments> linkOutcomes() {
		return Stream.of(
			Arguments.of("Prism » ✔ Linked.", (Consumer<PluginHarness>) (harness) -> { }),
			Arguments.of("Prism » ⚠ The key was saved, but Prism did not accept this server.",
				(Consumer<PluginHarness>) (harness) -> harness.failNextRegistrationsWith(ConnectionState.UNAUTHORIZED)),
			Arguments.of("Prism » ⚠ The key was saved, but Prism did not accept this server.",
				(Consumer<PluginHarness>) (harness) -> harness.failNextRegistrationsWith(ConnectionState.UNREACHABLE)),
			Arguments.of("Prism » ⚠ The key was saved, but Prism did not accept this server.",
				(Consumer<PluginHarness>) (harness) -> harness.failNextRegistrationsWith(ConnectionState.INVALID_URL)),
			Arguments.of("Prism » ⚠ The key was saved, but Prism did not accept this server.",
				(Consumer<PluginHarness>) (harness) -> harness.failNextRegistrationsWith(ConnectionState.SERVER_DELETED)),
			Arguments.of("Prism » ⚠ The key was saved, but Prism did not accept this server.",
				(Consumer<PluginHarness>) (harness) -> harness.rejectNextRegistrationsWith(ConnectionState.OK))
		);
	}

	@Test
	void testPlayerWithoutAdminPermissionIsDeniedBeforeAnythingIsSaved() {
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();
		String configBefore = harness.configFile.currentText();

		execute(player, "prism link " + NEW_KEY);

		Assertions.assertEquals(List.of("Prism » ⚠ You do not have permission to link Prism."), player.replies);
		Assertions.assertEquals(configBefore, harness.configFile.currentText());
		Assertions.assertEquals(1, harness.destinations.size());
	}

	@Test
	void testPublicKeyIsRefusedWithoutTouchingTheConfig() {
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();
		String configBefore = harness.configFile.currentText();

		execute(admin, "prism link prism_pk_Q7x9Lm2Vb4Kp8Rt1");

		Assertions.assertEquals(1, admin.replies.size());
		Assertions.assertFalse(admin.replies.get(0).contains("prism_pk_Q7x9Lm2Vb4Kp8Rt1"));
		Assertions.assertEquals(configBefore, harness.configFile.currentText());
	}

	@ParameterizedTest
	@MethodSource("linkOutcomes")
	void testLinkSavesTheKeyAndSecretNeverAppearsInAnyReplyOrLogLine(String expectedReplyPrefix, Consumer<PluginHarness> arrange)
		throws InterruptedException {
		arrange.accept(harness);
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		execute(admin, "prism link " + NEW_KEY);
		harness.scheduler.drainAsync();
		execute(admin, "prism status");

		Assertions.assertTrue(admin.replies.get(0).startsWith("Prism » ⚠ Chat commands can be logged"), admin.replies::toString);
		Assertions.assertTrue(admin.replies.stream().anyMatch((line) -> line.startsWith(expectedReplyPrefix)), admin.replies::toString);
		List<String> everything = new ArrayList<>(admin.replies);
		everything.addAll(harness.log.all());
		everything.forEach((line) -> Assertions.assertFalse(line.contains(NEW_KEY), line));
		ConfigLoad<PaperConfig> saved = PluginConfigEngine.load(PaperConfig.class, harness.configFile, harness.log);
		Assertions.assertEquals(NEW_KEY, saved.root().prism.apiKey);
	}

	private void execute(PluginHarness.RecordingSender sender, String input) {
		manager.commandExecutor().executeCommand(sender, input).join();
	}

	private List<String> suggest(PluginHarness.RecordingSender sender, String input) {
		return manager.suggestionFactory().suggestImmediately(sender, input).list().stream().map(Suggestion::suggestion).toList();
	}

	private void awaitReply(PluginHarness.RecordingSender sender, String lastLinePrefix) throws InterruptedException {
		harness.scheduler.drainAsync();
		Assertions.assertTrue(sender.replies.stream().anyMatch((line) -> line.startsWith(lastLinePrefix)), sender.replies::toString);
	}
}
