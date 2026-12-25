package cc.fascinated.prism.minecraft.update;

import java.nio.file.Path;

/**
 * Outcome of one update check. Only {@link StagedReady} carries a file, and that file already matches the signed release.
 */
public sealed interface UpdateCheckResult permits UpdateCheckResult.Unavailable, UpdateCheckResult.Failed, UpdateCheckResult.UpToDate,
	UpdateCheckResult.Rejected, UpdateCheckResult.StagedReady {

	/**
	 * Nothing is published for this platform yet. This is expected, not an error, so it is never logged.
	 */
	record Unavailable(String reason) implements UpdateCheckResult {}

	/**
	 * The update server could not be reached or answered with an error. The next check may succeed, so callers log it
	 * once per run of failures rather than on every check.
	 */
	record Failed(String reason) implements UpdateCheckResult {}

	record UpToDate(String currentVersion) implements UpdateCheckResult {}

	/**
	 * An artifact failed a signature or integrity check. The update must not be applied.
	 */
	record Rejected(String reason) implements UpdateCheckResult {}

	record StagedReady(String version, Path stagedJar) implements UpdateCheckResult {}
}
