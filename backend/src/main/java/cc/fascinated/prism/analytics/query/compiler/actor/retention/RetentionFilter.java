package cc.fascinated.prism.analytics.query.compiler.actor.retention;

/**
 * Keeps the cohorts whose key has the value. Keys are validated by the caller against the kind's split allowlist, or are
 * {@code dropped_off}.
 *
 * @param key   the split key
 * @param value the value to keep
 */
public record RetentionFilter(String key, String value) {
}
