package cc.fascinated.prism.minecraft.update;

import java.nio.file.Path;

/**
 * Places a verified Prism jar where its server loads it on the next start. The placement rules belong to the server
 * software, so each platform supplies its own.
 */
public interface UpdateInstaller {

	/**
	 * Installs a jar that already matches its signed release. The installer copies the jar and leaves the original in
	 * place.
	 *
	 * @param version the version the jar carries
	 * @param verifiedJar the staged jar, already checked against the signed release
	 * @return whether the jar is in place for the next start
	 */
	InstallOutcome install(String version, Path verifiedJar);
}
