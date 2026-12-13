package cc.fascinated.prism.analytics.clickhouse;

import java.util.regex.Pattern;

/**
 * Validates names that Prism places into ClickHouse statements as identifiers (database, storage policy). Only
 * letters, digits and underscores pass, so such a name never needs quoting or escaping.
 */
public final class ClickHouseIdentifiers {

	private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z0-9_]+");

	/**
	 * Fails unless the value is made of letters, digits and underscores.
	 *
	 * @param value       the name to check; {@code null} is rejected
	 * @param settingName the configuration key named in the error message
	 * @throws IllegalStateException if the value is not a safe identifier
	 */
	public static void requireSafe(String value, String settingName) {
		if (value == null || !SAFE_IDENTIFIER.matcher(value).matches()) {
			throw new IllegalStateException("Invalid " + settingName + " '" + value
				+ "': use only letters, digits and underscores");
		}
	}
}
