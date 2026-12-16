package cc.fascinated.prism.analytics.actor.model;

import java.util.regex.Pattern;

/**
 * The syntax of actor kind names, shared by pack presets and ingest. The name {@link #UNATTRIBUTED} is what events
 * without an actor pair store; no enabled kind uses it.
 */
public final class ActorKindNames {

	/** The {@code actor_kind} stored for events that carry no actor pair. */
	public static final String UNATTRIBUTED = "generic";

	private static final Pattern KIND_PATTERN = Pattern.compile("[a-z][a-z0-9_]{0,31}");

	/**
	 * Checks a kind name against the shared syntax, without checking that any project enables it.
	 *
	 * @param kind the candidate name, possibly {@code null}
	 * @return whether the name is a well-formed kind
	 */
	public static boolean isWellFormed(String kind) {
		return kind != null && KIND_PATTERN.matcher(kind).matches();
	}
}
