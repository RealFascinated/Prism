package cc.fascinated.prism.common.security.crypto;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Generates unguessable random strings for API keys and emailed links.
 */
public final class SecureTokens {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int RANDOM_BYTES = 32;

	/**
	 * Creates a random token carrying 256 bits of entropy.
	 *
	 * @return 43 URL-safe characters, safe to place in a link without encoding
	 */
	public static String generate() {
		byte[] random = new byte[RANDOM_BYTES];
		RANDOM.nextBytes(random);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
	}
}
