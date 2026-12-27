package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import java.util.Map;

/**
 * Refuses the request fields an actor answer does not support. Each answer lists its fields with whether the request
 * sets them, so a field that the answer would ignore is rejected instead of silently dropped.
 */
final class ActorRequestFields {

	/**
	 * Rejects the first field the request sets that the answer does not support.
	 *
	 * @param setFields  the field names with whether the request sets each, in the order they are checked
	 * @param answerName the answer the fields are not available with, as the error message names it
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the field
	 */
	static void rejectUnsupported(Map<String, Boolean> setFields, String answerName) {
		for (Map.Entry<String, Boolean> entry : setFields.entrySet()) {
			if (entry.getValue()) {
				throw QueryErrors.invalid(entry.getKey() + " is not available with " + answerName);
			}
		}
	}
}
