package cc.fascinated.prism.common.validation;

/**
 * The syntax of the lower-case names a project pack declares for itself: actor kinds, lifecycle streams, reporting
 * layers and page ids. Stated once so every pack name follows the same rule.
 */
public final class Identifier {

	/** The regular expression every identifier matches, as written in the published schemas. */
	public static final String PATTERN = "^[a-z][a-z0-9_]{0,31}$";

	private static final int MAX_LENGTH = 32;

	/**
	 * Checks an identifier against the shared syntax.
	 *
	 * @param identifier the candidate name, possibly {@code null}
	 * @return whether the name is well formed
	 */
	public static boolean isWellFormed(String identifier) {
		if (identifier == null || identifier.isEmpty() || identifier.length() > MAX_LENGTH) {
			return false;
		}
		char first = identifier.charAt(0);
		if (first < 'a' || first > 'z') {
			return false;
		}
		for (int index = 1; index < identifier.length(); index++) {
			char character = identifier.charAt(index);
			if ((character < 'a' || character > 'z') && (character < '0' || character > '9') && character != '_') {
				return false;
			}
		}
		return true;
	}
}
