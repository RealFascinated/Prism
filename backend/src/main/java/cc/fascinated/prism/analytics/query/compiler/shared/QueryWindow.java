package cc.fascinated.prism.analytics.query.compiler.shared;

/**
 * The resolved time range of a query.
 *
 * @param fromEpoch start of the first bucket, epoch seconds; the start of the range for a table query
 * @param toEpoch   end of the last bucket (exclusive), epoch seconds
 * @param interval  the bucket width; {@code null} for a table query
 */
public record QueryWindow(long fromEpoch, long toEpoch, QueryInterval interval) {
}
