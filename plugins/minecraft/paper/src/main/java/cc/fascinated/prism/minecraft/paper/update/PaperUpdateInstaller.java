package cc.fascinated.prism.minecraft.paper.update;

import cc.fascinated.prism.minecraft.update.InstallOutcome;
import cc.fascinated.prism.minecraft.update.UpdateInstaller;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Installs an update the way Paper applies plugin updates: the new jar goes into the {@code update} folder beside the
 * running jar, under the running jar's name, and Paper swaps it in on the next start. The copy is written to a temporary
 * file that Paper ignores and then moved into place atomically, so a crash never leaves a half-written jar for Paper to load.
 */
public final class PaperUpdateInstaller implements UpdateInstaller {

	private static final String UPDATE_DIRECTORY = "update";
	private static final String PARTIAL_PREFIX = "prism-update-";
	private static final String PARTIAL_SUFFIX = ".part";

	private final Path runningJar;
	private final Path pluginsDirectory;

	/**
	 * @param runningJar the jar this plugin was loaded from
	 * @param pluginsDirectory the server's plugins folder, where Paper loads plugins from and where its update folder sits
	 */
	public PaperUpdateInstaller(Path runningJar, Path pluginsDirectory) {
		this.runningJar = runningJar.toAbsolutePath();
		this.pluginsDirectory = pluginsDirectory.toAbsolutePath();
	}

	/**
	 * Refuses a jar outside the plugins folder: Paper copies plugins that lack its mapping attribute into
	 * {@code plugins/.paper-remapped} and loads that copy, so an update written beside the copy would never be read.
	 */
	@Override
	public InstallOutcome install(String version, Path verifiedJar) {
		if (!pluginsDirectory.equals(runningJar.getParent())) {
			return new InstallOutcome.Failed("the running jar " + runningJar + " is not directly inside " + pluginsDirectory
				+ ", so Paper would not load an update placed beside it");
		}
		Path updateDirectory = pluginsDirectory.resolve(UPDATE_DIRECTORY);
		Path target = updateDirectory.resolve(runningJar.getFileName());
		try {
			Files.createDirectories(updateDirectory);
			Path partial = Files.createTempFile(updateDirectory, PARTIAL_PREFIX, PARTIAL_SUFFIX);
			try {
				Files.copy(verifiedJar, partial, StandardCopyOption.REPLACE_EXISTING);
				Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
			} finally {
				Files.deleteIfExists(partial);
			}
			return new InstallOutcome.Installed(target);
		} catch (IOException exception) {
			return new InstallOutcome.Failed("could not copy Prism " + version + " into " + updateDirectory + ": " + exception.getMessage());
		}
	}
}
