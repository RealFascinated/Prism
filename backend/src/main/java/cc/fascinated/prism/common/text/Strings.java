package cc.fascinated.prism.common.text;

/**
 * Plain string helpers shared across features.
 */
public final class Strings {

	/**
	 * Cuts a text down to at most {@code maxLength} characters. Cuts by UTF-16 code unit, so a surrogate pair split at
	 * the boundary is left half-formed.
	 *
	 * @param text      the text to cut, may be {@code null}
	 * @param maxLength the longest result allowed
	 * @return the text unchanged when it already fits, otherwise its first {@code maxLength} characters; {@code null}
	 *         when {@code text} is {@code null}
	 */
	public static String truncate(String text, int maxLength) {
		if (text == null || text.length() <= maxLength) {
			return text;
		}
		return text.substring(0, maxLength);
	}
}
