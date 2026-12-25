package cc.fascinated.prism.analytics.actor.model;

/**
 * The names events without an actor pair store under, and the kind the generic preset enables.
 */
public final class ActorKindNames {

	/**
	 * The kind the generic preset enables, which every project has. Not the preset id ({@code generic}) nor
	 * {@link #UNATTRIBUTED}; a test keeps it equal to the preset file's kind.
	 */
	public static final String GENERIC = "actor";

	/** The {@code actor_kind} stored for events that carry no actor pair. */
	public static final String UNATTRIBUTED = "generic";
}
