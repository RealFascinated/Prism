package cc.fascinated.prism.apikey.model;

/**
 * Constant names match the {@code api_keys.kind} CHECK values. {@code SECRET} keys are never exposed: header only, any
 * origin (backends, games, scripts). {@code PUBLIC} keys are safe to embed in page source or apps: header or body, and
 * only from their {@code allowed_origins}.
 */
public enum ApiKeyKind {
	SECRET,
	PUBLIC
}
