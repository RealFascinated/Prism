package cc.fascinated.prism.minecraft.entry;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns the virtual host a player typed into a lowercase DNS name for {@code join_host}. Anything else (an IP
 * literal, a control character, a malformed name) is dropped, because the host is only ever a label.
 */
public final class EntryHostNormalizer {

	private static final int MAX_HOST_LENGTH = 253;
	private static final Pattern IPV4_PATTERN = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
	private static final Pattern DNS_NAME_PATTERN = Pattern.compile("(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)*[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");

	/**
	 * Normalizes a host without any DNS lookup.
	 *
	 * @param rawHost the host as the platform reports it, or null
	 * @return the lowercase name without a final dot, or null when the host is absent or not a DNS name
	 */
	public static String normalize(String rawHost) {
		if (rawHost == null) {
			return null;
		}
		String host = rawHost.strip().toLowerCase(Locale.ROOT);
		if (host.endsWith(".")) {
			host = host.substring(0, host.length() - 1);
		}
		if (host.isEmpty() || host.length() > MAX_HOST_LENGTH || host.contains(":") || IPV4_PATTERN.matcher(host).matches()) {
			return null;
		}
		return DNS_NAME_PATTERN.matcher(host).matches() ? host : null;
	}
}
