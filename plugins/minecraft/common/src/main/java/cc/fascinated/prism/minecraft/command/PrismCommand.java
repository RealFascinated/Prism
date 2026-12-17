package cc.fascinated.prism.minecraft.command;

import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginSender;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import cc.fascinated.prism.minecraft.status.StatusRenderer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;

/**
 * The {@code /prism} command: {@code status} and {@code info} show the report to anyone; {@code reload} needs the
 * console or {@link PluginSender#ADMIN_PERMISSION}. Platform adapters register it and pass the arguments through.
 */
public final class PrismCommand {

	private static final String STATUS = "status";
	private static final String INFO = "info";
	private static final String RELOAD = "reload";

	private final PluginRuntime runtime;

	/**
	 * Creates the command.
	 *
	 * @param runtime the runtime whose status is shown and whose configuration is reloaded
	 */
	public PrismCommand(PluginRuntime runtime) {
		this.runtime = runtime;
	}

	/**
	 * Runs the command. A reload finishes off the server thread, so its reply arrives later through the sender.
	 *
	 * @param sender whoever typed the command
	 * @param arguments the words after {@code /prism}
	 */
	public void execute(PluginSender sender, String[] arguments) {
		String subcommand = arguments.length == 1 ? arguments[0].toLowerCase(Locale.ROOT) : "";
		if (STATUS.equals(subcommand) || INFO.equals(subcommand)) {
			replyAll(sender, StatusRenderer.render(runtime.status()));
			return;
		}
		if (RELOAD.equals(subcommand)) {
			if (!canReload(sender)) {
				sender.reply(Component.text("You do not have permission to reload Prism."));
				return;
			}
			CompletableFuture<PluginStatus> reloaded = runtime.reloadAsync();
			reloaded.thenAccept((status) -> {
				sender.reply(Component.text("Prism configuration reloaded."));
				replyAll(sender, StatusRenderer.render(status));
			});
			return;
		}
		sender.reply(Component.text(canReload(sender) ? "Usage: /prism status|reload" : "Usage: /prism status"));
	}

	/**
	 * Returns the words that may follow {@code /prism} for this sender. Subcommands the sender may not run are never
	 * offered.
	 *
	 * @param sender whoever is typing
	 * @param arguments the words typed after {@code /prism} so far
	 * @return the matching subcommands, empty when more than one word is typed
	 */
	public List<String> suggest(PluginSender sender, String[] arguments) {
		if (arguments.length > 1) {
			return List.of();
		}
		String prefix = arguments.length == 0 ? "" : arguments[0].toLowerCase(Locale.ROOT);
		List<String> candidates = new ArrayList<>(List.of(STATUS, INFO));
		if (canReload(sender)) {
			candidates.add(RELOAD);
		}
		return candidates.stream().filter((candidate) -> candidate.startsWith(prefix)).toList();
	}

	private static boolean canReload(PluginSender sender) {
		return sender.isConsole() || sender.hasPermission(PluginSender.ADMIN_PERMISSION);
	}

	private static void replyAll(PluginSender sender, List<Component> lines) {
		for (Component line : lines) {
			sender.reply(line);
		}
	}
}
