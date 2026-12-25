package cc.fascinated.prism.minecraft.update;

import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Runs the update checks of a running plugin off the server thread: the first one about a minute after start, then one
 * every check interval. A verified jar is handed to the {@link UpdateInstaller} and announced once. The next check asks
 * the checker about the staged version rather than the running one, so a version that is already staged is never
 * downloaded again.
 */
public final class UpdateService {

	/** How often the timer wakes to see whether a check is due. The first check is due one tick after start. */
	static final Duration TICK_INTERVAL = Duration.ofMinutes(1);

	private final PluginScheduler scheduler;
	private final UpdateChecker checker;
	private final UpdateInstaller installer;
	private final PluginLog log;
	private final Clock clock;
	private final Path stagingDirectory;
	private final String platform;
	private final String pluginVersion;
	private final Consumer<String> readyListener;

	private volatile boolean stopped;
	private volatile Duration checkInterval;
	private volatile Instant nextCheckAt;
	private Runnable cancelTimer;

	/** Only touched by {@link #checkNow()}, which never overlaps with itself because checks are hours apart. */
	private String stagedVersion;
	private Path stagedJar;
	/** Whether the previous check failed to reach the update server, so the next failure is not logged again. */
	private boolean checkFailing;

	/**
	 * Creates the service. Nothing runs until {@link #start(Duration)}.
	 *
	 * @param scheduler the platform's timers and background threads
	 * @param checker runs one check against the backend's signed release
	 * @param installer places a verified jar for the next start
	 * @param log the server console
	 * @param clock the time source for the check schedule
	 * @param stagingDirectory existing directory where verified jars are kept
	 * @param platform the platform key in the release, such as {@code paper}
	 * @param pluginVersion the version this plugin is running
	 * @param readyListener receives the version each time a new jar is installed
	 */
	public UpdateService(PluginScheduler scheduler, UpdateChecker checker, UpdateInstaller installer, PluginLog log, Clock clock,
		Path stagingDirectory, String platform, String pluginVersion, Consumer<String> readyListener) {
		this.scheduler = scheduler;
		this.checker = checker;
		this.installer = installer;
		this.log = log;
		this.clock = clock;
		this.stagingDirectory = stagingDirectory;
		this.platform = platform;
		this.pluginVersion = pluginVersion;
		this.readyListener = readyListener;
	}

	/**
	 * Clears downloads left by an earlier run and starts the check timer. A download from an earlier run is already copied
	 * into place or was not needed, so deleting it loses nothing.
	 *
	 * @param interval the time between two checks
	 */
	public synchronized void start(Duration interval) {
		clearStagingDirectory();
		checkInterval = interval;
		nextCheckAt = clock.instant().plus(TICK_INTERVAL);
		cancelTimer = scheduler.scheduleRepeating(TICK_INTERVAL, this::tick);
	}

	/**
	 * Stops the timer. A check already running finishes its download but installs nothing.
	 */
	public synchronized void stop() {
		stopped = true;
		if (cancelTimer != null) {
			cancelTimer.run();
		}
	}

	private void tick() {
		if (stopped || clock.instant().isBefore(nextCheckAt)) {
			return;
		}
		nextCheckAt = clock.instant().plus(checkInterval);
		scheduler.runAsync(this::checkNow);
	}

	/**
	 * Runs one check and acts on its result. Every failure is logged as one line and never escapes, so a bad night on
	 * the update server cannot disturb the plugin.
	 */
	void checkNow() {
		if (stopped) {
			return;
		}
		try {
			boolean stagedFileExists = stagedJar != null && Files.exists(stagedJar);
			String checkedVersion = stagedFileExists ? stagedVersion : pluginVersion;
			UpdateCheckResult result = checker.check(checkedVersion, platform);
			if (result instanceof UpdateCheckResult.Failed failure) {
				if (!checkFailing) {
					log.warn("Prism update check failed: " + failure.reason());
				}
				checkFailing = true;
			} else {
				checkFailing = false;
			}
			switch (result) {
				case UpdateCheckResult.Failed failure -> {
				}
				case UpdateCheckResult.Unavailable unavailable -> {
				}
				case UpdateCheckResult.UpToDate upToDate -> {
				}
				case UpdateCheckResult.Rejected rejected -> log.warn("Prism update was rejected: " + rejected.reason());
				case UpdateCheckResult.StagedReady staged -> install(staged);
			}
		} catch (RuntimeException exception) {
			log.warn("Prism update check failed: " + exception.getMessage());
		}
	}

	private void install(UpdateCheckResult.StagedReady staged) {
		if (stopped) {
			deleteQuietly(staged.stagedJar());
			return;
		}
		switch (installer.install(staged.version(), staged.stagedJar())) {
			case InstallOutcome.Failed failed -> {
				log.warn("Prism " + staged.version() + " was downloaded but could not be installed: " + failed.reason());
				deleteQuietly(staged.stagedJar());
			}
			case InstallOutcome.Installed installed -> {
				if (stagedJar != null) {
					deleteQuietly(stagedJar);
				}
				stagedVersion = staged.version();
				stagedJar = staged.stagedJar();
				readyListener.accept(staged.version());
			}
		}
	}

	private void clearStagingDirectory() {
		try {
			Files.createDirectories(stagingDirectory);
			try (Stream<Path> leftovers = Files.list(stagingDirectory)) {
				leftovers.forEach(this::deleteQuietly);
			}
		} catch (IOException exception) {
			log.warn("Prism could not clear old update downloads: " + exception.getMessage());
		}
	}

	private void deleteQuietly(Path file) {
		try {
			Files.deleteIfExists(file);
		} catch (IOException exception) {
			log.warn("Prism could not delete an update download: " + exception.getMessage());
		}
	}
}
