package cc.fascinated.prism.minecraft.paper.scheduler;

import java.time.Duration;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

/**
 * Folia's backend for {@link ServerTasks}. Repeating and lifecycle work runs on the global region scheduler, and replies
 * run on the sender's entity scheduler. It is loaded by reflection only on Folia.
 */
public final class FoliaTasks implements ServerTasks.Backend {

	private final Plugin plugin;

	/**
	 * Creates the backend. Loaded reflectively by {@link ServerTasks}, which passes the owning plugin.
	 *
	 * @param plugin the plugin that owns the tasks
	 */
	public FoliaTasks(Plugin plugin) {
		this.plugin = plugin;
	}

	@Override
	public Runnable scheduleRepeating(Duration interval, Runnable task) {
		long ticks = ServerTasks.toTicks(interval);
		io.papermc.paper.threadedregions.scheduler.ScheduledTask scheduled = Bukkit.getGlobalRegionScheduler()
			.runAtFixedRate(plugin, (ignored) -> task.run(), ticks, ticks);
		return scheduled::cancel;
	}

	@Override
	public void runAsync(Runnable task) {
		Bukkit.getAsyncScheduler().runNow(plugin, (ignored) -> task.run());
	}

	@Override
	public void runOnSenderThread(CommandSender sender, Runnable task) {
		if (sender instanceof Entity entity) {
			entity.getScheduler().run(plugin, (ignored) -> task.run(), null);
			return;
		}
		task.run();
	}

	@Override
	public void runOnServerThread(Runnable task) {
		Bukkit.getGlobalRegionScheduler().execute(plugin, task);
	}
}
