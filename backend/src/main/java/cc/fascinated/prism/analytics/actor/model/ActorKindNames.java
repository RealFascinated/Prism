package cc.fascinated.prism.analytics.actor.model;

import cc.fascinated.prism.common.validation.Identifier;

/**
 * The names events without an actor pair store under, and the syntax of actor kind names shared by pack presets and
 * ingest.
 */
public final class ActorKindNames {

	/**
	 * The kind the generic preset enables, which every project has. Not the preset id ({@code generic}) nor
	 * {@link #UNATTRIBUTED}; a test keeps it equal to the preset file's kind.
	 */
	public static final String GENERIC = "actor";

	/** The {@code actor_kind} stored for events that carry no actor pair. */
	public static final String UNATTRIBUTED = "generic";

	/**
	 * Checks a kind name against the shared syntax, without checking that any project enables it.
	 *
	 * @param kind the candidate name, possibly {@code null}
	 * @return whether the name is a well-formed kind
	 */
	public static boolean isWellFormed(String kind) {
		return Identifier.isWellFormed(kind);
	}
}
