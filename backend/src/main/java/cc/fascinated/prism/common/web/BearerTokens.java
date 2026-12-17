package cc.fascinated.prism.common.web;

/**
 * Reads the token out of an {@code Authorization: Bearer} header. The scheme name is matched case-insensitively, as
 * RFC 9110 requires.
 */
public final class BearerTokens {

	private static final String PREFIX = "Bearer ";

	/**
	 * Extracts the token from an {@code Authorization} header value.
	 *
	 * @param authorization the header value, or {@code null} when the header is absent
	 * @return the trimmed token, or {@code null} when the header is absent or not a Bearer credential
	 */
	public static String of(String authorization) {
		if (authorization == null || authorization.length() < PREFIX.length()
			|| !authorization.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
			return null;
		}
		return authorization.substring(PREFIX.length()).trim();
	}
}
