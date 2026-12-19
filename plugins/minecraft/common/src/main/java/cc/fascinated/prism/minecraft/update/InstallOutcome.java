package cc.fascinated.prism.minecraft.update;

import java.nio.file.Path;

/**
 * Result of putting a verified jar where the server will load it. The two cases carry what the caller needs next.
 */
public sealed interface InstallOutcome permits InstallOutcome.Installed, InstallOutcome.Failed {

	/**
	 * @param installedJar where the jar now sits, so the server finds it on its next start
	 */
	record Installed(Path installedJar) implements InstallOutcome {}

	/**
	 * @param reason what went wrong, in plain words for the console
	 */
	record Failed(String reason) implements InstallOutcome {}
}
