package cc.fascinated.prism.common.validation;

/**
 * The property key format shared by ingest and queries, so a key that can be stored can be queried and the rule is
 * stated once. The format is {@code [A-Za-z_][A-Za-z0-9_]*}: no dots (a key can never read as a nested path) and no
 * quoting characters, which is what makes a validated key safe to embed in SQL as a quoted identifier.
 */
public final class PropertyKeys {

	/**
	 * Checks a property key against the shared format.
	 *
	 * @param key       the key to check
	 * @param maxLength longest accepted key in characters
	 * @return whether the key is valid
	 */
	public static boolean isValid(String key, int maxLength) {
		int length = key == null ? 0 : key.length();
		if (length == 0 || length > maxLength) {
			return false;
		}
		for (int index = 0; index < length; index++) {
			char character = key.charAt(index);
			boolean letterOrUnderscore = character == '_' || (character >= 'A' && character <= 'Z')
				|| (character >= 'a' && character <= 'z');
			if (!letterOrUnderscore && (index == 0 || character < '0' || character > '9')) {
				return false;
			}
		}
		return true;
	}
}
