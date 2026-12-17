package cc.fascinated.prism.minecraft.entry;

import java.util.Locale;

/**
 * Turns the client brand a platform reports, such as {@code vanilla} or {@code fabric}, into the token the events carry.
 * Platforms report the brand in any case and may include characters the token does not allow, so the value is folded
 * to a bounded lowercase token rather than rejected.
 */
public final class ClientBrand {

	/** The longest brand token an event carries. */
	static final int MAX_LENGTH = 64;

	/**
	 * Folds a brand to lowercase, replaces each character outside {@code a-z 0-9 . _ -} with {@code -}, and cuts it to
	 * {@value #MAX_LENGTH} characters.
	 *
	 * @param brand the brand as the platform reports it, or null when unknown
	 * @return the token, or null when the brand is unknown or blank
	 */
	public static String normalize(String brand) {
		if (brand == null || brand.isBlank()) {
			return null;
		}
		String folded = brand.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "-");
		return folded.length() > MAX_LENGTH ? folded.substring(0, MAX_LENGTH) : folded;
	}
}
