package cc.fascinated.prism.analytics.actor.model;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks the {@code values} list a declaration gives with {@link ValueFormat#ENUM}. Only an ENUM declaration carries
 * values, so a value list can never silently sit on a format that ignores it.
 */
public final class EnumValues {

	/**
	 * Checks a declaration's values against its format.
	 *
	 * @param owner the declaration the values belong to, named in the error message, for example {@code field platform}
	 * @param format the declared format
	 * @param values the declared values, or {@code null} when none were given
	 * @param maxLength the longest accepted value in characters, or {@code null} when the declaration sets none
	 * @throws IllegalArgumentException when an ENUM has no values, a value is blank, too long or repeated, or values are
	 *                                  given on another format
	 */
	public static void validate(String owner, ValueFormat format, List<String> values, Integer maxLength) {
		if (format != ValueFormat.ENUM) {
			if (values != null) {
				throw new IllegalArgumentException(owner + " values are only allowed with format ENUM");
			}
			return;
		}
		if (values == null || values.isEmpty()) {
			throw new IllegalArgumentException(owner + " with format ENUM needs a values list");
		}
		Set<String> seen = new HashSet<>();
		for (String value : values) {
			if (value == null || value.isBlank()) {
				throw new IllegalArgumentException(owner + " values must not be blank");
			}
			if (maxLength != null && value.length() > maxLength) {
				throw new IllegalArgumentException(owner + " value " + value + " is longer than " + maxLength
					+ " characters");
			}
			if (!seen.add(value)) {
				throw new IllegalArgumentException(owner + " lists value " + value + " twice");
			}
		}
	}
}
