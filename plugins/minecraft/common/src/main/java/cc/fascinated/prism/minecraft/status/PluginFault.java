package cc.fascinated.prism.minecraft.status;

/**
 * A problem that stops or limits delivery and needs an admin's attention.
 *
 * @param kind the kind of problem
 * @param setting the config option the problem concerns, or null when it is not about one option
 * @param detail one short sentence for the admin, free of secrets and internal details
 */
public record PluginFault(Kind kind, String setting, String detail) {

	/** The kinds of fault a runtime reports. */
	public enum Kind {
		MISSING_SETTING,
		INVALID_SETTING,
		INVALID_SERVER_ID,
		PERSISTENCE_FAILED,
		UNAUTHORIZED,
		PROJECT_ARCHIVED,
		INVALID_URL,
		UNREACHABLE,
		TEMPORARILY_UNAVAILABLE,
		REJECTED,
		/** A problem an adapter found in its own setup, such as a missing proxy reporter. */
		SETUP
	}
}
