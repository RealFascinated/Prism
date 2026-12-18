package cc.fascinated.prism.analytics.actor.model;

/**
 * The published rules of one enabled kind, read without loading the kind's entity.
 *
 * @param kind the kind name
 * @param rules the published rules as JSON text
 * @param fenced whether a mutation holds the fence of the kind's project
 */
public record ActorKindRules(String kind, String rules, boolean fenced) {
}
