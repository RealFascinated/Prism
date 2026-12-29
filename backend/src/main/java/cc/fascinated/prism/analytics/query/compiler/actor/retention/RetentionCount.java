package cc.fascinated.prism.analytics.query.compiler.actor.retention;

/**
 * How many actors of one group of the split were first seen on the same day and came back in the same way.
 *
 * @param state  the state of the split, empty without one
 * @param value  the first-touch value when the state is {@link RetentionMatrixSql#VALUE}, otherwise empty
 * @param item   the first day and the code of the variant, see {@link RetentionMatrixSql#DAY_STRIDE}
 * @param actors how many actors there are
 */
public record RetentionCount(String state, String value, long item, long actors) {
}
