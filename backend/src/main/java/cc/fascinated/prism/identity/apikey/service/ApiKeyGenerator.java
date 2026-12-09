package cc.fascinated.prism.identity.apikey.service;

import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.common.security.SecureTokens;

/**
 * Generates raw API keys: a recognisable kind prefix followed by 256 random bits, so a key is easy to spot in a
 * leaked config and impossible to guess.
 */
public final class ApiKeyGenerator {

	private static final int DISPLAY_RANDOM_CHARACTERS = 4;

	/**
	 * Creates a new random key.
	 *
	 * @param kind the kind of key, which decides the prefix ({@code prism_sk_} or {@code prism_pk_})
	 * @return the full raw key
	 */
	public static String generate(ApiKeyKind kind) {
		return prefixOf(kind) + SecureTokens.generate();
	}

	/**
	 * Returns the leading part of a key that is safe to store and show, so a key can be recognised in a list.
	 *
	 * @param kind the kind of key
	 * @param key the full raw key
	 * @return the kind prefix plus the first few random characters
	 */
	public static String displayPrefix(ApiKeyKind kind, String key) {
		return key.substring(0, prefixOf(kind).length() + DISPLAY_RANDOM_CHARACTERS);
	}

	private static String prefixOf(ApiKeyKind kind) {
		return kind == ApiKeyKind.SECRET ? "prism_sk_" : "prism_pk_";
	}
}
