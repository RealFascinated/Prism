package cc.fascinated.prism.minecraft.command;

import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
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
import org.incendo.cloud.permission.Permission;
import org.incendo.cloud.permission.PredicatePermission;
import org.incendo.cloud.suggestion.SuggestionProvider;

public final class PrismCommands {

	public static final String ADMIN_PERMISSION = "prism.admin";

	private static final CloudKey<Action> ACTION = CloudKey.of("action", Action.class);
	private static final Permission RELOAD_PERMISSION = Permission.anyOf(
		PredicatePermission.of(Sender::isConsole), Permission.of(ADMIN_PERMISSION));

	/**
	 * Registers Prism's commands with permission-aware completion. Reload stays parseable for everyone so a sender who
	 * types it without permission can receive the denial message.
	 *
	 * @param <C> the platform-specific sender type
	 * @param manager the platform's command manager
	 * @param commandName the root word players type before the subcommand, without the slash, such as {@code prism}
	 * @param runtime Prism's current configuration and delivery status
	 * @param beforeReload refreshes platform settings after permission is checked
	 */
	public static <C extends Sender> void register(
		CommandManager<C> manager, String commandName, PluginRuntime<?> runtime, Runnable beforeReload
	) {
		manager.exceptionController()
			.registerHandler(InvalidSyntaxException.class, context -> showUsage(manager, commandName, context.context().sender()))
			.registerHandler(ArgumentParseException.class, context -> showUsage(manager, commandName, context.context().sender()));

		manager.command(manager.commandBuilder(commandName)
			.commandDescription(Description.of("Shows Prism's delivery status, or reloads its configuration."))
			.optional(EnumParser.<C, Action>enumComponent(Action.class)
				.key(ACTION)
				.suggestionProvider(SuggestionProvider.blockingStrings((context, input) -> Arrays.stream(Action.values())
					.filter(action -> action != Action.RELOAD || manager.testPermission(context.sender(), RELOAD_PERMISSION).allowed())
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
					case STATUS, INFO -> StatusRenderer.render(runtime.status()).forEach(sender::reply);
					case RELOAD -> {
						if (!manager.testPermission(sender, RELOAD_PERMISSION).allowed()) {
							sender.reply(Component.text("You do not have permission to reload Prism."));
							return;
						}
						beforeReload.run();
						runtime.reloadAsync().thenAccept(status -> {
							sender.reply(Component.text("Prism configuration reloaded."));
							StatusRenderer.render(status).forEach(sender::reply);
						});
					}
				}
			}));
	}

	private static <C extends Sender> void showUsage(CommandManager<C> manager, String commandName, C sender) {
		sender.reply(Component.text(manager.testPermission(sender, RELOAD_PERMISSION).allowed()
			? "Usage: /" + commandName + " status|reload" : "Usage: /" + commandName + " status"));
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
		INFO,
		RELOAD
	}
}
