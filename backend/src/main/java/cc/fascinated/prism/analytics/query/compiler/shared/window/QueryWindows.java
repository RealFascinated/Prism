package cc.fascinated.prism.analytics.query.compiler.shared.window;

import static cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors.invalid;

import cc.fascinated.prism.analytics.query.compiler.shared.model.QueryInterval;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.time.Rfc3339;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.springframework.stereotype.Component;

/**
 * Turns the {@code from}, {@code to}, {@code interval} and {@code min_interval} of a request into the aligned
 * {@link QueryWindow} every compiler reads. Buckets are whole: the range is rounded outward to bucket boundaries, so
 * the raw table and every rollup return the same numbers.
 */
@Component
public class QueryWindows {

	public static final long USAGE_DAY_SECONDS = QueryInterval.ONE_DAY.seconds();

	private static final long NANOS_PER_MILLI = 1_000_000L;

	private final QueryProperties queryProperties;

	public QueryWindows(QueryProperties queryProperties) {
		this.queryProperties = queryProperties;
	}

	/**
	 * Resolves the window of an events or metrics query.
	 *
	 * @param request the request
	 * @param table   whether the query is a table query, which uses the range as given and has no buckets
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a bad range or interval
	 */
	public QueryWindow resolve(QueryRequest request, boolean table) {
		Instant from = parseInstant(request.from(), "from");
		Instant to = parseInstant(request.to(), "to");
		Duration range = checkRange(from, to);
		boolean comparing = Boolean.TRUE.equals(request.previousPeriod());
		Duration shift = Duration.between(from, to);
		if (table) {
			QueryWindow window = new QueryWindow(ceilMillis(from), ceilMillis(to), null);
			return comparing ? window.withPrevious(new QueryWindow(ceilMillis(from.minus(shift)), ceilMillis(from), null))
				: window;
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
			chosen = widenUntilItFits(from, to, chosen);
		} else if (minimum != null && requested.seconds() < minimum.seconds()) {
			throw invalid("interval cannot be shorter than min_interval " + minimum.wireName());
		}
		QueryWindow window = alignedWindow(from, to, chosen);
		return comparing ? window.withPrevious(alignedWindow(from.minus(shift), from, chosen)) : window;
	}

	/**
	 * Converts an instant to the first stored millisecond at or after it. Stored timestamps have millisecond precision,
	 * so this is the bound that keeps {@code timestamp >= bound} (and {@code timestamp < bound} for an end) exact for
	 * an instant between two milliseconds.
	 *
	 * @param instant the instant
	 * @return the millisecond, rounded up
	 */
	public static long ceilMillis(Instant instant) {
		return instant.toEpochMilli() + (instant.getNano() % NANOS_PER_MILLI > 0 ? 1 : 0);
	}

	/**
	 * Parses an RFC 3339 instant from a request.
	 *
	 * @param text      the text, or {@code null}
	 * @param fieldName the request field, for the error message
	 */
	public static Instant parseInstant(String text, String fieldName) {
		if (text == null) {
			throw invalid(fieldName + " is required");
		}
		try {
			return Rfc3339.parse(text);
		} catch (DateTimeParseException exception) {
			throw invalid(fieldName + " must be an RFC 3339 date and time, like 2026-01-31T12:00:00Z");
		}
	}

	/**
	 * Checks that the range is forward and within the maximum.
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

	/**
	 * Steps an auto interval up to the next wider one while the outward-aligned range would still exceed the bucket cap.
	 * Alignment can add up to two buckets, so a range near the cap may fit only one width up. A width that never fits
	 * is returned as the widest, and the bucket check then rejects it.
	 */
	private QueryInterval widenUntilItFits(Instant from, Instant to, QueryInterval start) {
		QueryInterval[] intervals = QueryInterval.values();
		QueryInterval chosen = start;
		for (int i = chosen.ordinal() + 1; i < intervals.length && bucketCount(from, to, chosen) > queryProperties.maxBuckets(); i++) {
			chosen = intervals[i];
		}
		return chosen;
	}

	private static long bucketCount(Instant from, Instant to, QueryInterval interval) {
		long step = interval.seconds();
		long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
		return (Math.ceilDiv(toSeconds, step) * step - Math.floorDiv(from.getEpochSecond(), step) * step) / step;
	}

	private QueryWindow alignedWindow(Instant from, Instant to, QueryInterval interval) {
		long step = interval.seconds();
		long fromEpoch = Math.floorDiv(from.getEpochSecond(), step) * step;
		long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
		long toEpoch = Math.ceilDiv(toSeconds, step) * step;
		checkBucketCount(fromEpoch, toEpoch, step);
		return QueryWindow.ofEpochSeconds(fromEpoch, toEpoch, interval);
	}

	/**
	 * Resolves the window of a usage query to the UTC days that start inside its range, so a range of 30 days covers 30
	 * days and the previous period of the same length never shares a day with it. A range inside one day takes that day.
	 * Usage is stored per day, so a requested interval must be {@code 1d} or {@code auto}.
	 *
	 * @param request the usage query
	 * @return the window, whose buckets are one day wide
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a bad range or interval, or
	 *                                                          too many days
	 */
	public QueryWindow resolveUsage(QueryRequest request) {
		Instant from = parseInstant(request.from(), "from");
		Instant to = parseInstant(request.to(), "to");
		checkRange(from, to);
		if (request.interval() != null) {
			QueryInterval requested = WireNamed.parse(QueryInterval.class, request.interval(), "interval");
			if (requested != QueryInterval.AUTO && requested.seconds() < USAGE_DAY_SECONDS) {
				throw invalid("interval must be 1d or longer for source usage");
			}
		}
		QueryWindow window = usageDays(from, to);
		return Boolean.TRUE.equals(request.previousPeriod())
			? window.withPrevious(usageDays(from.minus(Duration.between(from, to)), from)) : window;
	}

	private QueryWindow usageDays(Instant from, Instant to) {
		long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
		long fromSeconds = from.getEpochSecond() + (from.getNano() > 0 ? 1 : 0);
		long fromEpoch = Math.ceilDiv(fromSeconds, USAGE_DAY_SECONDS) * USAGE_DAY_SECONDS;
		long toEpoch = Math.ceilDiv(toSeconds, USAGE_DAY_SECONDS) * USAGE_DAY_SECONDS;
		if (fromEpoch >= toEpoch) {
			fromEpoch = Math.floorDiv(from.getEpochSecond(), USAGE_DAY_SECONDS) * USAGE_DAY_SECONDS;
			toEpoch = fromEpoch + USAGE_DAY_SECONDS;
		}
		checkBucketCount(fromEpoch, toEpoch, USAGE_DAY_SECONDS);
		return QueryWindow.ofEpochSeconds(fromEpoch, toEpoch, QueryInterval.ONE_DAY);
	}

	private void checkBucketCount(long fromEpoch, long toEpoch, long step) {
		if ((toEpoch - fromEpoch) / step > queryProperties.maxBuckets()) {
			throw invalid("The query would return more than " + queryProperties.maxBuckets()
				+ " points. Use a longer interval or a shorter time range");
		}
	}

	/**
	 * Picks the bucket width the way Grafana does: the range divided by {@code autoTargetPoints} is rounded to the
	 * nearest interval, with the halfway point between two intervals rounding up. The narrowest interval is the floor
	 * and the widest the ceiling; {@code maxBuckets} still bounds the result.
	 *
	 * @param range the length of the requested range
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
