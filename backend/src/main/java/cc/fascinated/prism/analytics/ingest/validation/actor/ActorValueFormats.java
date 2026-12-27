package cc.fascinated.prism.analytics.ingest.validation.actor;

import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.common.validation.DomainNames;
import cc.fascinated.prism.common.validation.TextFormats;
import cc.fascinated.prism.common.validation.UuidFormats;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The value checks behind the {@link ValueFormat} names a pack declares. Each check returns the value in the form it
 * is stored, so a host or country is normalised once here and never again.
 */
final class ActorValueFormats {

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
			case CANONICAL_UUID -> UuidFormats.isCanonical(value) ? Optional.of(value) : Optional.empty();
			case UUIDV7 -> UuidFormats.isV7(value) ? Optional.of(value) : Optional.empty();
			case DNS -> DomainNames.normalize(value);
			case PRINTABLE, TEXT -> TextFormats.isUsableText(value) ? Optional.of(value) : Optional.empty();
			case ISO_ALPHA2 -> isAlpha2(value) ? Optional.of(value.toUpperCase(Locale.ROOT)) : Optional.empty();
			case ENUM -> values.contains(value) ? Optional.of(value) : Optional.empty();
		};
	}

			private static boolean isAlpha2(String value) {
		return value.length() == 2 && value.chars().allMatch((character) -> (character >= 'A' && character <= 'Z')
			|| (character >= 'a' && character <= 'z'));
	}
}
