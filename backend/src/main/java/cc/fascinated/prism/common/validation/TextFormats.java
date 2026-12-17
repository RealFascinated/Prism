package cc.fascinated.prism.common.validation;

/**
 * Checks for free text a caller types or a client reports: the text must carry something and no control characters.
 */
public final class TextFormats {

	/**
	 * Checks a text value: not blank and free of control characters.
	 *
	 * @param value the text to check
	 * @return whether the text is usable as a value
	 */
	public static boolean isUsableText(String value) {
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
}
