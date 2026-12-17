package cc.fascinated.prism.analytics.clickhouse.sql;

import java.util.regex.Pattern;

/**
 * Quoting and validation for names Prism writes into ClickHouse SQL. Names it builds from user input are quoted as
 * identifiers; names from configuration must be plain identifiers, so they never need quoting.
 */
public final class ClickHouseSql {

	private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z0-9_]+");

	/**
	 * Quotes a string as a ClickHouse literal. Names come from a project-type pack, so quoting is enough; the partition
	 * value is always bound as a parameter instead.
	 *
	 * @param value the text to quote
	 * @return the quoted literal
	 */
	public static String literal(String value) {
		return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'";
	}

	/**
	 * Wraps a name in backticks so ClickHouse reads it as one identifier. The name must already be validated.
	 *
	 * @param name the identifier to quote
	 * @return the name in backticks
	 */
	public static String quoteIdentifier(String name) {
		return "`" + name + "`";
	}

	/**
	 * Fails unless the value is made of letters, digits and underscores.
	 *
	 * @param value       the name to check; {@code null} is rejected
	 * @param settingName the configuration key named in the error message
	 * @throws IllegalStateException if the value is not a safe identifier
	 */
	public static void requireSafeIdentifier(String value, String settingName) {
		if (value == null || !SAFE_IDENTIFIER.matcher(value).matches()) {
			throw new IllegalStateException("Invalid " + settingName + " '" + value
				+ "': use only letters, digits and underscores");
		}
	}
}
