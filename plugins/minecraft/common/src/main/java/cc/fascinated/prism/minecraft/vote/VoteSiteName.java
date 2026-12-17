package cc.fascinated.prism.minecraft.vote;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Checks the site name a vote plugin reports. Prism matches votes to a configured site by this exact name, so a name
 * outside the accepted form could never match and is skipped before it is sent.
 */
public final class VoteSiteName {

	/** A letter or digit, then up to 63 letters, digits, spaces, dots, dashes or underscores: at most 64 characters. */
	private static final Pattern ACCEPTED_FORM = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}");

	/**
	 * Trims a reported site name and checks it against the accepted form.
	 *
	 * @param reportedName the name the vote plugin reported, or null when it reported none
	 * @return the trimmed name, or empty when it is missing or not in the accepted form
	 */
	public static Optional<String> normalize(String reportedName) {
		if (reportedName == null) {
			return Optional.empty();
		}
		String trimmedName = reportedName.trim();
		return ACCEPTED_FORM.matcher(trimmedName).matches() ? Optional.of(trimmedName) : Optional.empty();
	}
}
