package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * The value checks behind the {@link ValueFormat} names a pack declares. Each check returns the value in the form it
 * is stored, so a host or country is normalised once here and never again.
 */
final class ActorValueFormats {

	private static final int MAX_DNS_NAME_LENGTH = 253;
	private static final int MAX_DNS_LABEL_LENGTH = 63;

	/**
	 * Checks a string against a declared format.
	 *
	 * @param format    the format the pack or preset declares
	 * @param value     the raw string from the client
	 * @param maxLength the longest accepted value in characters
	 * @param values the accepted values of an {@link ValueFormat#ENUM}; ignored by every other format
	 * @return the normalised value, or empty when the value does not have the format
	 */
	static Optional<String> normalize(ValueFormat format, String value, int maxLength, List<String> values) {
		if (value.length() > maxLength) {
			return Optional.empty();
		}
		return switch (format) {
			case CANONICAL_UUID -> isCanonicalUuid(value) ? Optional.of(value) : Optional.empty();
			case UUIDV7 -> isUuidV7(value) ? Optional.of(value) : Optional.empty();
			case DNS -> normalizeDnsName(value);
			case PRINTABLE, TEXT -> isText(value) ? Optional.of(value) : Optional.empty();
			case ISO_ALPHA2 -> isAlpha2(value) ? Optional.of(value.toUpperCase(Locale.ROOT)) : Optional.empty();
			case ENUM -> values.contains(value) ? Optional.of(value) : Optional.empty();
		};
	}

	/**
	 * Checks a text value: not blank and free of control characters.
	 *
	 * @param value the text to check
	 * @return whether the text is usable as a value
	 */
	static boolean isText(String value) {
		if (value.isBlank()) {
			return false;
		}
		for (int index = 0; index < value.length(); index++) {
			if (Character.isISOControl(value.charAt(index))) {
				return false;
			}
		}
		return true;
	}

	private static boolean isCanonicalUuid(String value) {
		if (value.length() != 36) {
			return false;
		}
		try {
			return UUID.fromString(value).toString().equals(value);
		} catch (IllegalArgumentException exception) {
			return false;
		}
	}

	private static boolean isUuidV7(String value) {
		if (!isCanonicalUuid(value)) {
			return false;
		}
		UUID uuid = UUID.fromString(value);
		return uuid.version() == 7 && uuid.variant() == 2;
	}

	/**
	 * Lowercases a host name and drops one trailing dot. Ports, paths, userinfo, IP literals and anything outside the
	 * letter-digit-hyphen labels are refused, so a forwarded address or a payload can never be stored as a host.
	 */
	private static Optional<String> normalizeDnsName(String value) {
		String host = value.toLowerCase(Locale.ROOT);
		if (host.endsWith(".")) {
			host = host.substring(0, host.length() - 1);
		}
		if (host.isEmpty() || host.length() > MAX_DNS_NAME_LENGTH) {
			return Optional.empty();
		}
		String[] labels = host.split("\\.", -1);
		for (String label : labels) {
			if (label.isEmpty() || label.length() > MAX_DNS_LABEL_LENGTH || label.charAt(0) == '-'
				|| label.charAt(label.length() - 1) == '-') {
				return Optional.empty();
			}
			for (int index = 0; index < label.length(); index++) {
				char character = label.charAt(index);
				boolean allowed = (character >= 'a' && character <= 'z') || (character >= '0' && character <= '9')
					|| character == '-';
				if (!allowed) {
					return Optional.empty();
				}
			}
		}
		return labels[labels.length - 1].chars().allMatch(Character::isDigit) ? Optional.empty() : Optional.of(host);
	}

	private static boolean isAlpha2(String value) {
		return value.length() == 2 && value.chars().allMatch((character) -> (character >= 'A' && character <= 'Z')
			|| (character >= 'a' && character <= 'z'));
	}
}
