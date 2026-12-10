package cc.fascinated.prism.analytics.query.compiler;

import static cc.fascinated.prism.analytics.query.compiler.QueryErrors.invalid;

import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import org.springframework.stereotype.Component;

/**
 * Turns the {@code from}, {@code to}, {@code interval} and {@code min_interval} of a request into the aligned
 * {@link QueryWindow} every compiler reads. Buckets are whole: the range is rounded outward to bucket boundaries, so
 * the raw table and every rollup return the same numbers.
 */
@Component
public class QueryWindows {

	private final QueryProperties queryProperties;

	public QueryWindows(QueryProperties queryProperties) {
		this.queryProperties = queryProperties;
	}

	/**
	 * Resolves the window of an events or metrics query.
	 *
	 * @param request the request
	 * @param table   whether the query is a table query, which uses the range as given and has no buckets
	 * @return the window
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a bad range or interval
	 */
	public QueryWindow resolve(QueryRequest request, boolean table) {
		Instant from = parseInstant(request.from(), "from");
		Instant to = parseInstant(request.to(), "to");
		Duration range = checkRange(from, to);
		if (table) {
			long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
			return new QueryWindow(from.getEpochSecond(), toSeconds, null);
		}
		QueryInterval requested = request.interval() == null ? QueryInterval.AUTO
			: WireNamed.parse(QueryInterval.class, request.interval(), "interval");
		QueryInterval minimum = request.minInterval() == null ? null
			: WireNamed.parse(QueryInterval.class, request.minInterval(), "min_interval");
		if (minimum == QueryInterval.AUTO) {
			throw invalid("min_interval must be a fixed interval, not auto");
		}
		QueryInterval chosen = requested;
		if (requested == QueryInterval.AUTO) {
			chosen = autoInterval(range);
			if (minimum != null && chosen.seconds() < minimum.seconds()) {
				chosen = minimum;
			}
		} else if (minimum != null && requested.seconds() < minimum.seconds()) {
			throw invalid("interval cannot be shorter than min_interval " + minimum.wireName());
		}
		return alignedWindow(from, to, chosen);
	}

	/**
	 * Parses an RFC 3339 instant from a request.
	 *
	 * @param text      the text, or {@code null}
	 * @param fieldName the request field, for the error message
	 * @return the instant
	 */
	public static Instant parseInstant(String text, String fieldName) {
		if (text == null) {
			throw invalid(fieldName + " is required");
		}
		try {
			return OffsetDateTime.parse(text).toInstant();
		} catch (DateTimeParseException exception) {
			throw invalid(fieldName + " must be an RFC 3339 date and time, like 2026-01-31T12:00:00Z");
		}
	}

	/**
	 * Checks that the range is forward and within the maximum.
	 *
	 * @return the length of the range
	 */
	public Duration checkRange(Instant from, Instant to) {
		if (!from.isBefore(to)) {
			throw invalid("from must be before to");
		}
		Duration range = Duration.between(from, to);
		if (range.compareTo(queryProperties.maxTimeRange()) > 0) {
			throw invalid("The time range can be at most " + queryProperties.maxTimeRange().toDays() + " days");
		}
		return range;
	}

	private QueryWindow alignedWindow(Instant from, Instant to, QueryInterval interval) {
		long step = interval.seconds();
		long fromEpoch = Math.floorDiv(from.getEpochSecond(), step) * step;
		long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
		long toEpoch = Math.ceilDiv(toSeconds, step) * step;
		if ((toEpoch - fromEpoch) / step > queryProperties.maxBuckets()) {
			throw invalid("The query would return more than " + queryProperties.maxBuckets()
				+ " points. Use a longer interval or a shorter time range");
		}
		return new QueryWindow(fromEpoch, toEpoch, interval);
	}

	/**
	 * Picks the bucket width the way Grafana does: the range divided by {@code autoTargetPoints} is rounded to the
	 * nearest interval, with the halfway point between two intervals rounding up. The narrowest interval is the floor
	 * and the widest the ceiling; {@code maxBuckets} still bounds the result.
	 *
	 * @param range the length of the requested range
	 * @return the bucket width
	 */
	private QueryInterval autoInterval(Duration range) {
		double rawSeconds = (double) range.toSeconds() / queryProperties.autoTargetPoints();
		QueryInterval[] intervals = QueryInterval.values();
		QueryInterval chosen = intervals[1];
		for (int i = 2; i < intervals.length; i++) {
			double halfway = (chosen.seconds() + intervals[i].seconds()) / 2.0;
			if (rawSeconds < halfway) {
				break;
			}
			chosen = intervals[i];
		}
		return chosen;
	}
}
