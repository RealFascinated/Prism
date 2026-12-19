package cc.fascinated.prism.minecraft.update;

import java.nio.file.Path;

/**
 * Outcome of one update check. Only {@link StagedReady} carries a file, and that file already matches the signed manifest.
 */
public sealed interface UpdateCheckResult permits UpdateCheckResult.Unavailable, UpdateCheckResult.UpToDate, UpdateCheckResult.Rejected, UpdateCheckResult.StagedReady {

	/**
	 * No update could be checked. This is not an error: nothing is published, or the network failed, and the next check may succeed.
	 */
	record Unavailable(String reason) implements UpdateCheckResult {}

	record UpToDate(String currentVersion) implements UpdateCheckResult {}

	/**
	 * An artifact failed a signature or integrity check. The update must not be applied.
	 */
	record Rejected(String reason) implements UpdateCheckResult {}

	record StagedReady(String version, Path stagedJar) implements UpdateCheckResult {}
}
