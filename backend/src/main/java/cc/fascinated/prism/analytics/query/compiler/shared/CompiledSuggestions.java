package cc.fascinated.prism.analytics.query.compiler.shared;

import java.util.Map;

/**
 * A property value lookup ready to run.
 *
 * @param sql        parameterised ClickHouse SQL; rows have {@code suggestion} and {@code occurrences}
 * @param parameters query parameters by name
 */
public record CompiledSuggestions(String sql, Map<String, Object> parameters) {
}
