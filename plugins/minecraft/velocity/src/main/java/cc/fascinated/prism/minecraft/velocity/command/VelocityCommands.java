package cc.fascinated.prism.minecraft.velocity.command;

import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.ProxyServer;
import net.kyori.adventure.text.Component;
import org.incendo.cloud.SenderMapper;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.velocity.VelocityCommandManager;

public final class VelocityCommands {

	public static void register(PluginContainer plugin, ProxyServer proxy, PluginRuntime runtime) {
		SenderMapper<CommandSource, VelocitySender> senderMapper = SenderMapper.create(VelocitySender::new, VelocitySender::source);
		VelocityCommandManager<VelocitySender> manager = new VelocityCommandManager<>(
			plugin, proxy, ExecutionCoordinator.simpleCoordinator(), senderMapper);
		PrismCommands.register(manager, runtime, () -> {});
	}

	private record VelocitySender(CommandSource source) implements PrismCommands.Sender {

		@Override
		public boolean isConsole() {
			return source instanceof ConsoleCommandSource;
		}

		@Override
		public void reply(Component message) {
			source.sendMessage(message);
		}
	}
}
