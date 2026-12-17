package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.common.exception.ApiException;
import java.util.Arrays;

/**
 * How an offset counts a return. {@code EXACT} needs activity on the offset day, {@code ROLLING} needs any activity from
 * the offset through the horizon, and {@code SURVIVAL} needs activity on every day from day zero through the offset.
 */
public enum RetentionVariant {

	EXACT("exact"),
	ROLLING("rolling"),
	SURVIVAL("survival");

	private final String wireName;

	RetentionVariant(String wireName) {
		this.wireName = wireName;
	}

	/**
	 * @return the name the query uses
	 */
	public String wireName() {
		return this.wireName;
	}

	/**
	 * Reads the variant a request names.
	 *
	 * @param wireName the variant from the request
	 * @return the variant
	 * @throws ApiException 400 {@code invalid_query} when the name is not a variant
	 */
	public static RetentionVariant parse(String wireName) {
		return Arrays.stream(values())
			.filter((variant) -> variant.wireName.equals(wireName))
			.findFirst()
			.orElseThrow(() -> QueryErrors.invalid("variant must be exact, rolling or survival"));
	}
}
