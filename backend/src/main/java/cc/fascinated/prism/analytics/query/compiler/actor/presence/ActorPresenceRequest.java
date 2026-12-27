package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindow;
import java.time.Instant;

/**
 * The presence options of a request, after the service has parsed the wire values.
 *
 * @param measure              the measure answered
 * @param from                 the requested range start
 * @param to                   the requested range end
 * @param byServer             whether a series is returned per server
 * @param partitionValue       the partition selected, or {@code null}
 * @param windowMembership     whether an acquisition breakdown is limited to the range
 * @param limit                the acquisition group limit, or {@code null} for the default
 * @param acquisitionDimension the acquisition dimension, or {@code null}
 * @param buckets              the aligned bucket window of a series, or {@code null} for other measures
 */
public record ActorPresenceRequest(PresenceMeasure measure, Instant from, Instant to, boolean byServer,
	String partitionValue, boolean windowMembership, Integer limit, String acquisitionDimension, QueryWindow buckets) {
}
