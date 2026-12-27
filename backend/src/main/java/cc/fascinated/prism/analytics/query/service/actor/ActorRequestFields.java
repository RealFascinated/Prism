package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Refuses the request fields an actor answer does not support, so a field that the answer would ignore is rejected
 * instead of silently dropped.
 */
final class ActorRequestFields {

	/** The request fields an answer may refuse, in the order they are checked and therefore reported. */
	enum Field {
		AGGREGATION((request) -> request.aggregation() != null),
		EVENT_NAME((request) -> request.eventName() != null),
		METRIC((request) -> request.metric() != null),
		METRICS((request) -> request.metrics() != null && !request.metrics().isEmpty()),
		PROPERTY((request) -> request.property() != null),
		GROUP_BY((request) -> request.groupBy() != null && !request.groupBy().isEmpty()),
		INNER((request) -> request.inner() != null),
		COHORT((request) -> request.cohort() != null),
		PER((request) -> request.per() != null),
		VALUE_BUCKETS((request) -> request.valueBuckets() != null),
		ORDER_BY((request) -> request.orderBy() != null),
		LIMIT((request) -> request.limit() != null),
		MIN_INTERVAL((request) -> request.minInterval() != null),
		INTERVAL((request) -> request.interval() != null),
		STREAM((request) -> request.stream() != null),
		FILTERS((request) -> request.filters() != null && !request.filters().isEmpty()),
		HORIZON_DAYS((request) -> request.horizonDays() != null && !request.horizonDays().isEmpty()),
		ACQUISITION_DIMENSION((request) -> request.acquisitionDimension() != null),
		ACQUISITION_VALUE((request) -> request.acquisitionValue() != null),
		PRESENCE((request) -> request.presence() != null),
		COHORT_MATRIX((request) -> request.cohortMatrix() != null),
		DISTRIBUTION((request) -> request.distribution() != null),
		SAMPLE((request) -> request.sample() != null),
		DIFFERENCE((request) -> request.difference() != null);

		private final Predicate<QueryRequest> isSet;

		Field(Predicate<QueryRequest> isSet) {
			this.isSet = isSet;
		}
	}

	/**
	 * Rejects the first field the request sets that is not among the allowed ones.
	 *
	 * @param request    the query
	 * @param answerName the answer the fields are not available with, as the error message names it
	 * @param allowed    the fields the answer takes or ignores
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the field
	 */
	static void rejectAllExcept(QueryRequest request, String answerName, Set<Field> allowed) {
		Map<String, Boolean> unsupported = new LinkedHashMap<>();
		for (Field field : Field.values()) {
			if (!allowed.contains(field)) {
				unsupported.put(field.name().toLowerCase(Locale.ROOT), field.isSet.test(request));
			}
		}
		rejectUnsupported(unsupported, answerName);
	}

	/**
	 * Refuses a window longer than an answer may read.
	 *
	 * @param window  the requested days
	 * @param maxDays the most days the window may hold
	 * @param subject the answer as the error message names it, with its article
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the window is too long
	 */
	static void requireSpan(ActorWindow window, int maxDays, String subject) {
		if (window.dayCount() > maxDays) {
			throw QueryErrors.invalid(subject + " may span at most " + maxDays + " days; narrow the window");
		}
	}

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
