package cc.fascinated.prism.common.validation;

import java.util.regex.Pattern;

/**
 * The syntax of the lower-case names a project pack declares for itself: actor kinds, lifecycle streams, reporting
 * layers and page ids. Stated once so every pack name follows the same rule.
 */
public final class Identifier {

	/** The regular expression every identifier matches, as written in the published schemas. */
	public static final String PATTERN = "^[a-z][a-z0-9_]{0,31}$";

	private static final Pattern IDENTIFIER_PATTERN = Pattern.compile(PATTERN);

	/**
	 * Checks an identifier against the shared syntax.
	 *
	 * @param identifier the candidate name, possibly {@code null}
	 * @return whether the name is well formed
	 */
	public static boolean isWellFormed(String identifier) {
		return identifier != null && IDENTIFIER_PATTERN.matcher(identifier).matches();
	}
}
