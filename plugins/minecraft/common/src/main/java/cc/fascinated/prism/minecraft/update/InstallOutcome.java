package cc.fascinated.prism.minecraft.update;

/**
 * Result of putting a verified jar where the server will load it. A failure carries the reason for the console.
 */
public sealed interface InstallOutcome permits InstallOutcome.Installed, InstallOutcome.Failed {

	/** The jar is in place, so the server loads it on its next start. */
	record Installed() implements InstallOutcome {}

	/**
	 * @param reason what went wrong, in plain words for the console
	 */
	record Failed(String reason) implements InstallOutcome {}
}
