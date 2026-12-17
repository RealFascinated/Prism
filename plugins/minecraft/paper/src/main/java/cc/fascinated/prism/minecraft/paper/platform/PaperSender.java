package cc.fascinated.prism.minecraft.paper.platform;

import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import cc.fascinated.prism.minecraft.platform.PluginSender;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

/** A Bukkit command sender, such as the console or a player, seen through the shared sender interface. */
public final class PaperSender implements PluginSender {

	private final CommandSender sender;
	private final ServerTasks tasks;

	/**
	 * Wraps a sender.
	 *
	 * @param sender the console, player or command block that receives messages
	 * @param tasks delivers replies on the sender's own thread
	 */
	public PaperSender(CommandSender sender, ServerTasks tasks) {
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
	public void reply(Component message) {
		tasks.runOnSenderThread(sender, () -> {
			if (isConsole()) {
				sender.sendMessage(PlainTextComponentSerializer.plainText().serialize(message));
			} else {
				sender.sendMessage(message);
			}
		});
	}
}
