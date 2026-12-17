package cc.fascinated.prism.minecraft.command;

import cc.fascinated.prism.minecraft.config.SecretKeyFormat;
import cc.fascinated.prism.minecraft.lifecycle.LinkResult;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.StatusRenderer;
import java.util.Arrays;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.description.Description;
import org.incendo.cloud.exception.ArgumentParseException;
import org.incendo.cloud.exception.InvalidSyntaxException;
import org.incendo.cloud.key.CloudKey;
import org.incendo.cloud.parser.standard.EnumParser;
import org.incendo.cloud.parser.standard.StringParser;
import org.incendo.cloud.permission.Permission;
import org.incendo.cloud.permission.PredicatePermission;
import org.incendo.cloud.suggestion.SuggestionProvider;

public final class PrismCommands {

	public static final String ADMIN_PERMISSION = "prism.admin";

	private static final CloudKey<Action> ACTION = CloudKey.of("action", Action.class);
	private static final CloudKey<String> API_KEY = CloudKey.of("api_key", String.class);
	private static final Permission ADMIN_ACTION_PERMISSION = Permission.anyOf(
		PredicatePermission.of(Sender::isConsole), Permission.of(ADMIN_PERMISSION));

	/**
	 * Registers Prism's commands with permission-aware completion. Reload and link stay parseable for everyone so a sender
	 * who types them without permission can receive the denial message.
	 *
	 * @param <C> the platform-specific sender type
	 * @param manager the platform's command manager
	 * @param commandName the root word players type before the subcommand, without the slash, such as {@code prism}
	 * @param runtime Prism's current configuration and delivery status
	 * @param afterReload refreshes platform settings once a reload has applied the new config; runs on the reload's background thread
	 */
	public static <C extends Sender> void register(
		CommandManager<C> manager, String commandName, PluginRuntime<?> runtime, Runnable afterReload
	) {
		manager.exceptionController()
			.registerHandler(InvalidSyntaxException.class, context -> showUsage(manager, commandName, context.context().sender()))
			.registerHandler(ArgumentParseException.class, context -> showUsage(manager, commandName, context.context().sender()));

		manager.command(manager.commandBuilder(commandName)
			.commandDescription(Description.of("Shows Prism's delivery status, or reloads its configuration."))
			.optional(EnumParser.<C, Action>enumComponent(Action.class)
				.key(ACTION)
				.suggestionProvider(SuggestionProvider.blockingStrings((context, input) -> Arrays.stream(Action.values())
					.filter(action -> action != Action.RELOAD || manager.testPermission(context.sender(), ADMIN_ACTION_PERMISSION).allowed())
					.map(action -> action.name().toLowerCase(Locale.ROOT))
					.toList())))
			.handler(context -> {
				C sender = context.sender();
				Action action = context.getOrDefault(ACTION, null);
				if (action == null) {
					showUsage(manager, commandName, sender);
					return;
				}
				switch (action) {
					case STATUS -> StatusRenderer.render(runtime.status()).forEach(sender::reply);
					case RELOAD -> {
						if (!manager.testPermission(sender, ADMIN_ACTION_PERMISSION).allowed()) {
							sender.reply(Component.text("You do not have permission to reload Prism."));
							return;
						}
						runtime.reloadAsync()
							.thenAccept((status) -> {
								afterReload.run();
								sender.reply(Component.text("Prism configuration reloaded."));
								StatusRenderer.render(status).forEach(sender::reply);
							})
							.exceptionally((failure) -> {
								sender.reply(Component.text("Prism could not reload its configuration. Check the server log."));
								return null;
							});
					}
				}
			}));

		manager.command(manager.commandBuilder(commandName)
			.literal("link")
			.commandDescription(Description.of("Saves a secret key for this project and checks that Prism accepts it."))
			.required(API_KEY, StringParser.stringParser())
			.handler(context -> link(manager, runtime, context.sender(), context.get(API_KEY))));
	}

	/**
	 * Saves and checks a secret key. The key is never echoed or logged: replies name only what failed, and a player is told
	 * that chat commands may be logged by the server.
	 *
	 * @param <C> the platform-specific sender type
	 * @param manager the platform's command manager, which checks the admin permission
	 * @param runtime the runtime that saves the key and verifies it with Prism
	 * @param sender the sender who typed the command
	 * @param apiKey the key as typed
	 */
	private static <C extends Sender> void link(CommandManager<C> manager, PluginRuntime<?> runtime, C sender, String apiKey) {
		if (!manager.testPermission(sender, ADMIN_ACTION_PERMISSION).allowed()) {
			sender.reply(Component.text("You do not have permission to link Prism."));
			return;
		}
		String problem = SecretKeyFormat.problemWith(apiKey);
		if (problem != null) {
			sender.reply(Component.text(problem));
			return;
		}
		if (!sender.isConsole()) {
			sender.reply(Component.text("Chat commands can be logged by the server. Use the console to keep the key private."));
		}
		runtime.linkAsync(apiKey)
			.thenAccept(result -> sender.reply(Component.text(linkMessage(result))))
			.exceptionally(failure -> {
				sender.reply(Component.text("The key could not be checked. Run the command again."));
				return null;
			});
	}

	/**
	 * Words the outcome of a link for the sender. A saved key is never described as working unless Prism accepted it.
	 *
	 * @param result what the link did
	 * @return the one-line reply
	 */
	private static String linkMessage(LinkResult result) {
		PluginFault problem = result.problem();
		if (problem == null) {
			return "Linked. Prism accepted the secret key and this server is registered.";
		}
		if (!result.saved()) {
			return "The key was not saved. " + problem.detail();
		}
		return "The key was saved, but Prism did not accept this server. " + problem.detail();
	}

	private static <C extends Sender> void showUsage(CommandManager<C> manager, String commandName, C sender) {
		sender.reply(Component.text(manager.testPermission(sender, ADMIN_ACTION_PERMISSION).allowed()
			? "Usage: /" + commandName + " status|reload, or /" + commandName + " link <api_key>"
			: "Usage: /" + commandName + " status"));
	}

	public interface Sender {

		boolean isConsole();

		/**
		 * Delivers a reply on the sender's thread, even if a reload finished in the background.
		 *
		 * @param message the line to send
		 */
		void reply(Component message);
	}

	private enum Action {
		STATUS,
		RELOAD
	}
}
