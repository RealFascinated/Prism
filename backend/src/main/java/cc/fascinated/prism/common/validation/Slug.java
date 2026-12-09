package cc.fascinated.prism.common.validation;

/**
 * The URL-safe handle format shared by orgs and projects, so the rule is stated once.
 */
public final class Slug {

	public static final String PATTERN = "[a-z0-9]+(-[a-z0-9]+)*";
	public static final String MESSAGE = "Use lowercase letters, numbers and single hyphens";
}
