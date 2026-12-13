package cc.fascinated.prism.common.text;

import java.util.Locale;

/**
 * Measures how different two texts are, for suggesting the closest known name to one that was not found.
 */
public final class EditDistance {

	/**
	 * The Levenshtein distance between two texts: the fewest single-character insertions, deletions and replacements
	 * that turn one into the other. Case is ignored.
	 *
	 * @param first the first text
	 * @param second the second text
	 * @return the distance, 0 for texts that differ only in case
	 */
	public static int between(String first, String second) {
		String left = first.toLowerCase(Locale.ROOT);
		String right = second.toLowerCase(Locale.ROOT);
		int[] previous = new int[right.length() + 1];
		int[] current = new int[right.length() + 1];
		for (int column = 0; column <= right.length(); column++) {
			previous[column] = column;
		}
		for (int row = 1; row <= left.length(); row++) {
			current[0] = row;
			for (int column = 1; column <= right.length(); column++) {
				int replacement = previous[column - 1] + (left.charAt(row - 1) == right.charAt(column - 1) ? 0 : 1);
				current[column] = Math.min(replacement, Math.min(previous[column] + 1, current[column - 1] + 1));
			}
			int[] swap = previous;
			previous = current;
			current = swap;
		}
		return previous[right.length()];
	}
}
