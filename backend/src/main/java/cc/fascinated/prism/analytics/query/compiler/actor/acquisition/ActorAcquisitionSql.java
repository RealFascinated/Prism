package cc.fascinated.prism.analytics.query.compiler.actor.acquisition;

/**
 * SQL for acquisition: the first touch of each actor, read as the tuple
 * {@link cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows#touch} builds. It never changes with how the
 * actor later behaves, so a cohort's group is always the entrant's original value.
 */
public final class ActorAcquisitionSql {

	/**
	 * Most distinct first-touch values a grouped cohort reports. Values beyond it fold into one {@code other} group, so
	 * the group count stays bounded before execution. The missing-value groups sit outside this cap and are never folded.
	 */
	public static final int MAX_VALUE_GROUPS = 50;

	/**
	 * @param touch the touch column
	 * @return whether the actor's first touch had a value, as a SQL condition
	 */
	public static String hasValue(String touch) {
		return "(" + touch + ".1 = 1 AND " + touch + ".2 = 1)";
	}

	/**
	 * @param touch the touch column
	 * @return the value of the actor's first touch, empty when it had none, as a SQL expression
	 */
	public static String value(String touch) {
		return "if(" + hasValue(touch) + ", " + touch + ".3, '')";
	}
}
