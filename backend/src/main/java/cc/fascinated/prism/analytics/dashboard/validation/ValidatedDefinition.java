package cc.fascinated.prism.analytics.dashboard.validation;

import tools.jackson.databind.JsonNode;

/**
 * A dashboard definition that passed validation.
 *
 * @param definition the canonical document: the submitted one with every schema default filled in
 * @param json the canonical document as compact JSON text, ready to store
 * @param schemaVersion the document format version it declares
 */
public record ValidatedDefinition(JsonNode definition, String json, int schemaVersion) {
}
