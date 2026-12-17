package cc.fascinated.prism.minecraft.velocity.platform;

import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import com.velocitypowered.api.scheduler.Scheduler;
import java.time.Duration;

public record VelocityScheduler(Scheduler scheduler, Object plugin) implements PluginScheduler {

	@Override
	public Runnable scheduleRepeating(Duration interval, Runnable task) {
		return scheduler.buildTask(plugin, task).delay(interval).repeat(interval).schedule()::cancel;
	}

	@Override
	public void runAsync(Runnable task) {
		scheduler.buildTask(plugin, task).schedule();
	}
}
