package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.minecraft.PluginSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

/** A Bukkit command sender, such as the console or a player, seen through the shared sender interface. */
final class PaperSender implements PluginSender {

	private final CommandSender sender;
	private final ServerTasks tasks;

	/**
	 * Wraps a sender.
	 *
	 * @param sender the console, player or command block that receives messages
	 * @param tasks delivers replies on the sender's own thread
	 */
	PaperSender(CommandSender sender, ServerTasks tasks) {
		this.sender = sender;
		this.tasks = tasks;
	}

	@Override
	public boolean isConsole() {
		return sender instanceof ConsoleCommandSender;
	}

	@Override
	public boolean hasPermission(String permission) {
		return sender.hasPermission(permission);
	}

	@Override
	public void reply(String message) {
		tasks.runOnSenderThread(sender, () -> sender.sendMessage(message));
	}
}
