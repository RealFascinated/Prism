package cc.fascinated.prism.common.validation;

import java.util.regex.Pattern;

/**
 * The property key format shared by ingest and queries, so a key that can be stored can be queried and the rule is
 * stated once. The charset has no dots (a key can never read as a nested path) and no quoting characters, which is
 * what makes a validated key safe to embed in SQL as a quoted identifier.
 */
public final class PropertyKeys {

	private static final Pattern PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

	/**
	 * Checks a property key against the shared format.
	 *
	 * @param key       the key to check
	 * @param maxLength longest accepted key in characters
	 * @return whether the key is valid
	 */
	public static boolean isValid(String key, int maxLength) {
		return key != null && key.length() <= maxLength && PATTERN.matcher(key).matches();
	}
}
