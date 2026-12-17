package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import java.util.Arrays;

/**
 * The acquisition period a retention matrix row covers. A week starts on Monday, UTC; a month is a calendar month.
 */
public enum RetentionPeriod {

	DAY("day"),
	WEEK("week"),
	MONTH("month");

	private final String wireName;

	RetentionPeriod(String wireName) {
		this.wireName = wireName;
	}

	/**
	 * @return the name the query uses
	 */
	public String wireName() {
		return this.wireName;
	}

	/**
	 * Reads the period a request names.
	 *
	 * @param wireName the period from the request
	 * @return the period
	 * @throws ApiException 400 {@code invalid_query} when the name is not a period
	 */
	public static RetentionPeriod parse(String wireName) {
		return Arrays.stream(values())
			.filter((period) -> period.wireName.equals(wireName))
			.findFirst()
			.orElseThrow(() -> QueryErrors.invalid("period must be day, week or month"));
	}
}
