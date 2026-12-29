package cc.fascinated.prism.common.validation;

/**
 * Checks UUID strings in the canonical lowercase form the clients send.
 */
public final class UuidFormats {

	private static final int LENGTH = 36;
	private static final int VERSION_INDEX = 14;
	private static final int VARIANT_INDEX = 19;

	/**
	 * Checks that a string is a UUID in canonical form: 36 characters, lowercase, hyphenated.
	 *
	 * @param value the string to check
	 * @return whether the string is a canonical UUID
	 */
	public static boolean isCanonical(String value) {
		if (value.length() != LENGTH) {
			return false;
		}
		for (int index = 0; index < LENGTH; index++) {
			char character = value.charAt(index);
			boolean separator = index == 8 || index == 13 || index == 18 || index == 23;
			boolean allowed = separator ? character == '-'
				: (character >= '0' && character <= '9') || (character >= 'a' && character <= 'f');
			if (!allowed) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Checks that a string is a canonical UUIDv7 (RFC 9562 version 7, RFC variant).
	 *
	 * @param value the string to check
	 * @return whether the string is a canonical UUIDv7
	 */
	public static boolean isV7(String value) {
		return isCanonical(value) && value.charAt(VERSION_INDEX) == '7' && "89ab".indexOf(value.charAt(VARIANT_INDEX)) >= 0;
	}
}
