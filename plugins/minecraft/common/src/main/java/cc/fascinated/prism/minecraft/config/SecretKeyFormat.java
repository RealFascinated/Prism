package cc.fascinated.prism.minecraft.config;

import java.util.regex.Pattern;

/**
 * Checks a secret key typed into a command before it is saved. The rules follow the backend's key format: a secret key
 * starts with {@code prism_sk_} and has only URL-safe characters after it. Messages never repeat the key they reject.
 */
public final class SecretKeyFormat {

	private static final String SECRET_PREFIX = "prism_sk_";
	private static final String PUBLIC_PREFIX = "prism_pk_";
	private static final Pattern SECRET_KEY = Pattern.compile(SECRET_PREFIX + "[A-Za-z0-9_-]{1,120}");

	/**
	 * Says why a typed key cannot be saved, or that it can.
	 *
	 * @param key the key as typed, possibly null
	 * @return one sentence for the sender, or null when the key has the secret key format
	 */
	public static String problemWith(String key) {
		if (key == null || key.isBlank()) {
			return "Enter the secret key for this project.";
		}
		if (key.startsWith(PUBLIC_PREFIX)) {
			return "That is a public key. Use the secret key, which starts with " + SECRET_PREFIX + ".";
		}
		if (SECRET_KEY.matcher(key).matches()) {
			return null;
		}
		return "That is not a Prism secret key. It starts with " + SECRET_PREFIX + " and has no spaces.";
	}
}
