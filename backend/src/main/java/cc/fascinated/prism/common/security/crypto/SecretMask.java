package cc.fascinated.prism.common.security.crypto;

/**
 * Describes secret settings in {@code toString()} output, so a logged settings object shows whether a secret is set
 * without showing its value.
 */
public final class SecretMask {

	/**
	 * Describes a secret without its value.
	 *
	 * @param secret the secret text, or {@code null} when unset
	 * @return {@code <set>} when the secret is neither null nor blank, otherwise {@code <missing>}
	 */
	public static String describe(String secret) {
		return secret == null || secret.isBlank() ? "<missing>" : "<set>";
	}
}
