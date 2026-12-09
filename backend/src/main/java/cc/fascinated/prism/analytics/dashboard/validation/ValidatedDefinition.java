package cc.fascinated.prism.analytics.dashboard.validation;

/**
 * A dashboard definition that passed validation.
 *
 * @param json the document as compact JSON text, ready to store
 * @param schemaVersion the document format version it declares
 */
public record ValidatedDefinition(String json, int schemaVersion) {
}
