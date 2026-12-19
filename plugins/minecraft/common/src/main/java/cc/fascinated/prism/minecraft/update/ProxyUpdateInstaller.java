package cc.fascinated.prism.minecraft.update;

import cc.fascinated.prism.minecraft.platform.PluginLog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Installs an update on a proxy, which cannot replace the jar it runs from. The verified jar is copied beside the running
 * jar, and a JVM shutdown hook moves that copy over the running jar with one atomic rename when the proxy stops, so the
 * next start loads the new version. The hook runs during JVM shutdown, so it only does that rename: the hook thread and
 * the code it runs are created here, when the install is registered.
 */
public final class ProxyUpdateInstaller implements UpdateInstaller {

	private static final String SWAP_PREFIX = "prism-swap-";
	private static final String SWAP_SUFFIX = ".part";
	private static final String JAR_SUFFIX = ".jar";

	private final Path runningJar;
	private final PluginLog log;
	private final Consumer<Thread> shutdownHooks;
	private final AtomicReference<PendingSwap> pendingSwap = new AtomicReference<>();
	private Thread shutdownHook;

	/**
	 * @param runningJar the jar this plugin was loaded from
	 * @param log receives the warning when the swap fails at shutdown
	 * @param shutdownHooks registers the shutdown hook; the production value is {@code Runtime.getRuntime()::addShutdownHook}
	 */
	public ProxyUpdateInstaller(Path runningJar, PluginLog log, Consumer<Thread> shutdownHooks) {
		this.runningJar = runningJar.toAbsolutePath();
		this.log = log;
		this.shutdownHooks = shutdownHooks;
	}

	@Override
	public synchronized InstallOutcome install(String version, Path verifiedJar) {
		if (!Files.isRegularFile(runningJar) || !runningJar.getFileName().toString().endsWith(JAR_SUFFIX)) {
			return new InstallOutcome.Failed("the running plugin file " + runningJar + " is not a regular .jar file, so Prism cannot replace it");
		}
		Path swapJar = null;
		try {
			swapJar = Files.createTempFile(runningJar.getParent(), SWAP_PREFIX, SWAP_SUFFIX);
			Files.copy(verifiedJar, swapJar, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException exception) {
			deleteQuietly(swapJar);
			return new InstallOutcome.Failed("could not copy Prism " + version + " beside " + runningJar + ": " + exception.getMessage());
		}
		PendingSwap previous = pendingSwap.getAndSet(new PendingSwap(version, swapJar));
		if (previous != null) {
			deleteQuietly(previous.swapJar());
		}
		if (shutdownHook == null) {
			shutdownHook = new Thread(this::swapAtShutdown, "prism-update-swap");
			shutdownHooks.accept(shutdownHook);
		}
		return new InstallOutcome.Installed(runningJar);
	}

	/**
	 * Moves the pending copy over the running jar. A failed move keeps the copy in place and names it in the warning, so
	 * the admin can finish the update by hand.
	 */
	private void swapAtShutdown() {
		PendingSwap swap = pendingSwap.getAndSet(null);
		if (swap == null) {
			return;
		}
		try {
			Files.move(swap.swapJar(), runningJar, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException exception) {
			log.warn("Prism " + swap.version() + " could not replace " + runningJar.getFileName() + " at shutdown ("
				+ exception.getMessage() + "). Copy " + swap.swapJar() + " over " + runningJar + " by hand before the next start.");
		}
	}

	private void deleteQuietly(Path file) {
		if (file == null) {
			return;
		}
		try {
			Files.deleteIfExists(file);
		} catch (IOException exception) {
			log.warn("Prism could not delete an update copy at " + file + ": " + exception.getMessage());
		}
	}

	private record PendingSwap(String version, Path swapJar) {}
}
