package cc.fascinated.prism.client;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The actor a point belongs to: the kind of actor the project has enabled and the actor's identifier within that kind.
 *
 * @param kind lowercase, starts with a letter, then letters, digits and underscores; at most 32 characters
 * @param id the actor's identifier, not blank and at most 1024 characters; sent exactly as given, never truncated
 */
public record Actor(String kind, String id) {

	private static final Pattern KIND_PATTERN = Pattern.compile("[a-z][a-z0-9_]{0,31}");

	/**
	 * Checks both parts.
	 *
	 * @throws IllegalArgumentException when the kind does not match the pattern or the id is blank or too long
	 */
	public Actor {
		if (kind == null || !KIND_PATTERN.matcher(kind).matches()) {
			throw new IllegalArgumentException("actor kind must start with a lowercase letter and use lowercase letters, digits and underscores, at most 32 characters");
		}
		if (id == null || id.isBlank()) {
			throw new IllegalArgumentException("actor id must not be blank");
		}
		if (id.length() > IngestLimits.MAX_ACTOR_ID_LENGTH) {
			throw new IllegalArgumentException("actor id must be at most " + IngestLimits.MAX_ACTOR_ID_LENGTH + " characters");
		}
		Objects.requireNonNull(kind, "kind");
	}
}
