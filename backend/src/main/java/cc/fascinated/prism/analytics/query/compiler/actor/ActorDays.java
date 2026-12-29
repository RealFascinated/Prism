package cc.fascinated.prism.analytics.query.compiler.actor;

/**
 * Which observed days make an actor active on a day.
 *
 * @param activity whether the kind's activity events count, instead of the events of its streams
 * @param streams  the bits of the streams that count, where bit {@code n} is the kind's stream {@code n}; 0 counts
 *                 every stream
 */
public record ActorDays(boolean activity, int streams) {

	/** Days with an event of any stream. */
	public static final ActorDays ANY_STREAM = new ActorDays(false, 0);

	/** Days with an activity event. */
	public static final ActorDays ACTIVITY = new ActorDays(true, 0);
}
