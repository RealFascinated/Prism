package cc.fascinated.prism.common.web.ip;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Strict parsing of IP address literals. Only dotted-quad IPv4 and colon-separated IPv6 are accepted, so no DNS lookup
 * can happen and hostnames, ports, zone identifiers and octets with leading zeros are refused.
 */
public final class IpLiterals {

	private static final Pattern IPV4 = Pattern.compile(
		"(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)");
	private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");

	/**
	 * Parses an IPv4 or IPv6 literal into its canonical text.
	 *
	 * @param text the candidate address, surrounding whitespace is ignored
	 * @return the canonical address, or empty when the text is not a strict literal
	 */
	public static Optional<String> parse(String text) {
		return parseAddress(text).map(InetAddress::getHostAddress);
	}

	/**
	 * Parses an IPv4 or IPv6 literal into an address object.
	 *
	 * @param text the candidate address, surrounding whitespace is ignored
	 * @return the address, or empty when the text is not a strict literal
	 */
	public static Optional<InetAddress> parseAddress(String text) {
		if (text == null) {
			return Optional.empty();
		}
		String candidate = text.strip();
		if (!IPV4.matcher(candidate).matches() && !IPV6.matcher(candidate).matches()) {
			return Optional.empty();
		}
		try {
			// The patterns admit numeric literals only, so this never performs a name lookup.
			return Optional.of(InetAddress.getByName(candidate));
		} catch (UnknownHostException invalidLiteral) {
			return Optional.empty();
		}
	}
}
