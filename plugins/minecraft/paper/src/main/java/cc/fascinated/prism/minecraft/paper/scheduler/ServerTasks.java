package cc.fascinated.prism.minecraft.paper.scheduler;

import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import java.time.Duration;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

/**
 * Runs plugin work on the threads Paper or Folia allow. Paper uses the Bukkit scheduler. Folia uses its regionized
 * schedulers from {@code FoliaTasks}, which only Folia loads, so Paper never links a Folia class.
 */
public final class ServerTasks implements PluginScheduler {

	/** A class only the Folia server ships; its presence means regionized scheduling is available. */
	private static final String FOLIA_MARKER = "io.papermc.paper.threadedregions.RegionizedServer";
	private static final String FOLIA_BACKEND = "cc.fascinated.prism.minecraft.paper.scheduler.FoliaTasks";
	private static final long MILLISECONDS_PER_TICK = 50L;

	private final Backend backend;

	private ServerTasks(Backend backend) {
		this.backend = backend;
	}

	/**
	 * Picks the scheduler for the running server. Folia is detected by its own class, since its scheduler API also exists
	 * on Paper.
	 *
	 * @param plugin the plugin that owns the tasks
	 * @return the scheduler for this server
	 * @throws IllegalStateException when Folia is detected but its scheduler cannot be created
	 */
	public static ServerTasks create(Plugin plugin) {
		if (isFolia()) {
			return new ServerTasks(loadFoliaBackend(plugin));
		}
		return new ServerTasks(new PaperBackend(plugin));
	}

	@Override
	public Runnable scheduleRepeating(Duration interval, Runnable task) {
		return backend.scheduleRepeating(interval, task);
	}

	@Override
	public void runAsync(Runnable task) {
		backend.runAsync(task);
	}

	/**
	 * Runs a reply on the thread that owns the sender, so a command's answer never touches an entity from another thread.
	 *
	 * @param sender the command sender that receives the reply
	 * @param task the reply to deliver
	 */
	public void runOnSenderThread(CommandSender sender, Runnable task) {
		backend.runOnSenderThread(sender, task);
	}

	/**
	 * Runs a task on the server's main thread, for Bukkit calls that are not safe on the thread that fired an event.
	 *
	 * @param task the work to run
	 */
	public void runOnServerThread(Runnable task) {
		backend.runOnServerThread(task);
	}

	/**
	 * Converts an interval to whole server ticks, never less than one.
	 *
	 * @param interval the interval to convert
	 * @return the tick count
	 */
	public static long toTicks(Duration interval) {
		return Math.max(1L, interval.toMillis() / MILLISECONDS_PER_TICK);
	}

	/**
	 * Whether the running server is Folia, detected by its own class.
	 *
	 * @return true on Folia
	 */
	public static boolean isFolia() {
		try {
			Class.forName(FOLIA_MARKER, false, ServerTasks.class.getClassLoader());
			return true;
		} catch (ClassNotFoundException notFolia) {
			return false;
		}
	}

	private static Backend loadFoliaBackend(Plugin plugin) {
		try {
			return (Backend) Class.forName(FOLIA_BACKEND, true, ServerTasks.class.getClassLoader())
				.getConstructor(Plugin.class)
				.newInstance(plugin);
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException("Folia scheduling could not start.", failure);
		}
	}

	/** The platform-specific calls behind {@link ServerTasks}. Folia's implementation is loaded reflectively. */
	public interface Backend {

		/**
		 * Runs a task repeatedly, starting one interval from now.
		 *
		 * @param interval the time between two runs
		 * @param task what to run
		 * @return the action that stops the repetition
		 */
		Runnable scheduleRepeating(Duration interval, Runnable task);

		/**
		 * Runs a task off the server's threads.
		 *
		 * @param task what to run
		 */
		void runAsync(Runnable task);

		/**
		 * Runs a task on the thread that owns the sender.
		 *
		 * @param sender the command sender
		 * @param task what to run
		 */
		void runOnSenderThread(CommandSender sender, Runnable task);

		/**
		 * Runs a task on the server's main thread, for Bukkit calls that are not safe on the thread that fired an event.
		 *
		 * @param task what to run
		 */
		void runOnServerThread(Runnable task);
	}

	/** Paper's backend, on the Bukkit scheduler. */
	private static final class PaperBackend implements Backend {

		private final Plugin plugin;

		private PaperBackend(Plugin plugin) {
			this.plugin = plugin;
		}

		@Override
		public Runnable scheduleRepeating(Duration interval, Runnable task) {
			long ticks = toTicks(interval);
			org.bukkit.scheduler.BukkitTask bukkitTask = Bukkit.getScheduler().runTaskTimer(plugin, task, ticks, ticks);
			return bukkitTask::cancel;
		}

		@Override
		public void runAsync(Runnable task) {
			Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
		}

		@Override
		public void runOnSenderThread(CommandSender sender, Runnable task) {
			if (sender instanceof Entity) {
				Bukkit.getScheduler().runTask(plugin, task);
				return;
			}
			task.run();
		}

		@Override
		public void runOnServerThread(Runnable task) {
			Bukkit.getScheduler().runTask(plugin, task);
		}
	}
}
