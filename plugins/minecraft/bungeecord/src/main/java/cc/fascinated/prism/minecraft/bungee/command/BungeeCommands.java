package cc.fascinated.prism.minecraft.bungee.command;

import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.plugin.Plugin;
import org.incendo.cloud.SenderMapper;
import org.incendo.cloud.bungee.BungeeCommandManager;
import org.incendo.cloud.execution.ExecutionCoordinator;

public final class BungeeCommands {

	/**
	 * Registers Prism's admin command on the proxy under the given root word, with the shared subcommands.
	 *
	 * @param plugin the plugin the command belongs to
	 * @param runtime Prism's current configuration and delivery status
	 * @param commandName the root word without the slash, such as {@code prismb}
	 */
	public static void register(Plugin plugin, PluginRuntime<?> runtime, String commandName) {
		SenderMapper<CommandSender, BungeeSender> senderMapper = SenderMapper.create(BungeeSender::new, BungeeSender::source);
		BungeeCommandManager<BungeeSender> manager = new BungeeCommandManager<>(
			plugin, ExecutionCoordinator.simpleCoordinator(), senderMapper);
		PrismCommands.register(manager, commandName, runtime, () -> {});
	}

	private record BungeeSender(CommandSender source) implements PrismCommands.Sender {

		/**
		 * BungeeCord has no separate console sender type in its API, so every sender that is not a player is the
		 * console.
		 *
		 * @return whether this sender is not a player
		 */
		@Override
		public boolean isConsole() {
			return !(source instanceof ProxiedPlayer);
		}

		@Override
		public void reply(Component message) {
			source.sendMessage(PlainTextComponentSerializer.plainText().serialize(message));
		}
	}
}
