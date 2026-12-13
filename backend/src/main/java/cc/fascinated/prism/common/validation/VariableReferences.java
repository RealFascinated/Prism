package cc.fascinated.prism.common.validation;

import java.util.regex.Pattern;

/**
 * The reference a filter value uses to stand for a dashboard variable. Only a value that is exactly {@code ${name}},
 * with {@code name} an identifier, is a reference; the same text inside a longer value is not substituted.
 */
public final class VariableReferences {

	public static final Pattern REFERENCE = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");
}
