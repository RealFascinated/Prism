package cc.fascinated.prism.analytics.query.compiler.actor;

import java.util.List;

import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionValue;

/**
 * The shape of an actor query as a caller states it, before any rule or limit is checked.
 *
 * @param metrics     the metrics to report, all of one family
 * @param streamId    the lifecycle stream whose join and heartbeat events make an actor active, or {@code null} for a kind
 *                    without streams
 * @param partition   the partition to select, or {@code null} for every partition
 * @param window      the UTC days to report
 * @param horizonDays the cohort horizons in days, empty for a daily query
 * @param acquisitionDimension the first-touch dimension cohorts are grouped by, or {@code null} for no grouping
 * @param acquisitionValue the one acquisition group to select, or {@code null} for every group
 */
public record ActorRequest(List<ActorMetric> metrics, String streamId, ActorPartition partition, ActorWindow window,
	List<Integer> horizonDays, String acquisitionDimension, ActorAcquisitionValue acquisitionValue) {
}
