package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import java.util.List;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;

/**
 * A validated retention matrix request, with every value already parsed and checked against the kind's rules.
 *
 * @param period        the acquisition period of each row
 * @param variant       how an offset counts a return
 * @param horizonDays   the last offset, from 1 to {@link ActorQueryCompiler#MAX_HORIZON_DAYS}
 * @param minimumCohort the smallest cohort reported; smaller rows are suppressed and small values are not ranked
 * @param split         the split key, {@link RetentionMatrixSql#DROPPED_OFF}, or {@code null} for one group
 * @param filters       the cohort filters
 */
public record RetentionMatrixSpec(RetentionPeriod period, RetentionVariant variant, int horizonDays, int minimumCohort,
	String split, List<RetentionFilter> filters) {
}
