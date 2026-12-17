package cc.fascinated.prism.common.validation;

import java.util.UUID;

/**
 * Checks UUID strings in the canonical lowercase form the clients send.
 */
public final class UuidFormats {

	/**
	 * Checks that a string is a UUID in canonical form: 36 characters, lowercase, hyphenated.
	 *
	 * @param value the string to check
	 * @return whether the string is a canonical UUID
	 */
	public static boolean isCanonical(String value) {
		if (value.length() != 36) {
			return false;
		}
		try {
			return UUID.fromString(value).toString().equals(value);
		} catch (IllegalArgumentException exception) {
			return false;
		}
	}

	/**
	 * Checks that a string is a canonical UUIDv7 (RFC 9562 version 7, RFC variant).
	 *
	 * @param value the string to check
	 * @return whether the string is a canonical UUIDv7
	 */
	public static boolean isV7(String value) {
		if (!isCanonical(value)) {
			return false;
		}
		UUID uuid = UUID.fromString(value);
		return uuid.version() == 7 && uuid.variant() == 2;
	}
}
