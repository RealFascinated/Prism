package cc.fascinated.prism.analytics.query.compiler.actor.acquisition;

/**
 * Selects one acquisition group of a cohort query. {@code present} false selects the actors with no value for the
 * dimension; {@code present} true selects the actors whose value is {@code value}.
 *
 * @param present whether the group has a value
 * @param value   the value, {@code null} exactly when {@code present} is false
 */
public record ActorAcquisitionValue(boolean present, String value) {
}
