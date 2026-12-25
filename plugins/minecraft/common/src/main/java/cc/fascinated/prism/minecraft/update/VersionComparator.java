package cc.fascinated.prism.minecraft.update;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Orders plugin versions of the form {@code 1.2.3} or {@code 1.2.3-SNAPSHOT}. Numeric parts compare as numbers, so
 * {@code 1.10.0} is newer than {@code 1.9.0}.
 */
public final class VersionComparator {

	private static final Pattern VERSION_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)*)(?:-([0-9A-Za-z][0-9A-Za-z.-]*))?");

	/**
	 * Tells whether {@code candidate} is strictly newer than {@code current}. Missing trailing parts count as zero, and a
	 * release outranks the same core with a suffix. Equal versions are never newer, so an update is never applied twice.
	 *
	 * @throws IllegalArgumentException when either version is not in the accepted form
	 */
	public static boolean isNewer(String current, String candidate) {
		return compare(parse(candidate), parse(current)) > 0;
	}

	public static boolean isValid(String version) {
		return version != null && VERSION_PATTERN.matcher(version).matches();
	}

	/**
	 * Splits a valid version into its numeric core and optional suffix.
	 */
	private static ParsedVersion parse(String version) {
		if (!isValid(version)) {
			throw new IllegalArgumentException("not a version: " + version);
		}
		Matcher matcher = VERSION_PATTERN.matcher(version);
		matcher.matches();
		List<Long> core = Arrays.stream(matcher.group(1).split("\\.")).map(Long::parseLong).toList();
		return new ParsedVersion(core, matcher.group(2));
	}

	private static int compare(ParsedVersion left, ParsedVersion right) {
		int coreLength = Math.max(left.core().size(), right.core().size());
		for (int index = 0; index < coreLength; index++) {
			long leftPart = index < left.core().size() ? left.core().get(index) : 0L;
			long rightPart = index < right.core().size() ? right.core().get(index) : 0L;
			int comparison = Long.compare(leftPart, rightPart);
			if (comparison != 0) {
				return comparison;
			}
		}
		if (left.suffix() == null || right.suffix() == null) {
			return Boolean.compare(left.suffix() == null, right.suffix() == null);
		}
		return compareSuffixes(left.suffix(), right.suffix());
	}

	/**
	 * Compares two suffixes part by part, so the number in {@code rc9} is smaller than the one in {@code rc10}. Digit runs
	 * compare by value and text runs compare alphabetically; a digit run sorts before a text run.
	 */
	private static int compareSuffixes(String left, String right) {
		List<String> leftParts = suffixParts(left);
		List<String> rightParts = suffixParts(right);
		int partCount = Math.min(leftParts.size(), rightParts.size());
		for (int index = 0; index < partCount; index++) {
			int comparison = comparePart(leftParts.get(index), rightParts.get(index));
			if (comparison != 0) {
				return comparison;
			}
		}
		return Integer.compare(leftParts.size(), rightParts.size());
	}

	private static List<String> suffixParts(String suffix) {
		return List.of(suffix.split("(?<=\\d)(?=\\D)|(?<=\\D)(?=\\d)"));
	}

	private static int comparePart(String left, String right) {
		boolean leftNumeric = Character.isDigit(left.charAt(0));
		boolean rightNumeric = Character.isDigit(right.charAt(0));
		if (leftNumeric && rightNumeric) {
			String leftDigits = stripLeadingZeros(left);
			String rightDigits = stripLeadingZeros(right);
			if (leftDigits.length() != rightDigits.length()) {
				return Integer.compare(leftDigits.length(), rightDigits.length());
			}
			return leftDigits.compareTo(rightDigits);
		}
		if (leftNumeric != rightNumeric) {
			return leftNumeric ? -1 : 1;
		}
		return left.compareTo(right);
	}

	private static String stripLeadingZeros(String digits) {
		int firstSignificant = 0;
		while (firstSignificant < digits.length() - 1 && digits.charAt(firstSignificant) == '0') {
			firstSignificant++;
		}
		return digits.substring(firstSignificant);
	}

	/**
	 * A version split into its parts. {@code suffix} is null for a release.
	 */
	private record ParsedVersion(List<Long> core, String suffix) {}
}
