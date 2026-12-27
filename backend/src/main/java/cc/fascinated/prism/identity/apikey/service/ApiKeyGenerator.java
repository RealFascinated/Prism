package cc.fascinated.prism.identity.apikey.service;

import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.common.security.crypto.SecureTokens;
import java.util.regex.Pattern;

/**
 * Generates raw API keys: a recognisable kind prefix followed by 256 random bits, so a key is easy to spot in a
 * leaked config and impossible to guess.
 */
public final class ApiKeyGenerator {

	private static final int DISPLAY_RANDOM_CHARACTERS = 4;
	private static final Pattern KEY_FORMAT = Pattern.compile("prism_[A-Za-z0-9_-]{1,120}");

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
	 * Checks the shape of a raw key, so malformed input is rejected before any lookup.
	 *
	 * @param key the raw key as sent by the caller, possibly {@code null}
	 * @return {@code true} when the key has the {@code prism_} prefix and a bounded body of allowed characters
	 */
	public static boolean looksLikeKey(String key) {
		return key != null && KEY_FORMAT.matcher(key).matches();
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
