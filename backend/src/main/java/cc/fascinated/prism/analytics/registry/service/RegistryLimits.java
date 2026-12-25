package cc.fascinated.prism.analytics.registry.service;

import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.registry.config.RegistryProperties;

/**
 * Resolves the row limit of the registry list endpoints, so every listing refuses the same out-of-range limit.
 */
public final class RegistryLimits {

	/**
	 * Returns the number of rows a list request asks for, or the configured default when it gives no limit.
	 *
	 * @param limit      the requested limit, or {@code null} for the default
	 * @param properties the registry limits that set the default and the maximum
	 * @return the number of rows to return
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the limit is outside the
	 *                                                           allowed range
	 */
	public static int resolve(Integer limit, RegistryProperties properties) {
		if (limit == null) {
			return properties.defaultLimit();
		}
		if (limit < 1 || limit > properties.maxLimit()) {
			throw QueryErrors.invalid("limit must be between 1 and " + properties.maxLimit());
		}
		return limit;
	}
}
