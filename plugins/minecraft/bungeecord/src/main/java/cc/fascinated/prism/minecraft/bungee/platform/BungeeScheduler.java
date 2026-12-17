package cc.fascinated.prism.minecraft.bungee.platform;

import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.api.scheduler.ScheduledTask;
import net.md_5.bungee.api.scheduler.TaskScheduler;

/**
 * Runs the shared runtime's timers and background work on the BungeeCord scheduler.
 *
 * @param scheduler the proxy's task scheduler
 * @param plugin the plugin that owns the tasks
 */
public record BungeeScheduler(TaskScheduler scheduler, Plugin plugin) implements PluginScheduler {

	@Override
	public Runnable scheduleRepeating(Duration interval, Runnable task) {
		ScheduledTask scheduled = scheduler.schedule(plugin, task, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
		return scheduled::cancel;
	}

	@Override
	public void runAsync(Runnable task) {
		scheduler.runAsync(plugin, task);
	}
}
