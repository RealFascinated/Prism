package cc.fascinated.prism.common.web;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

/**
 * Resolves the real client IP. The configured header (default {@code CF-Connecting-IP}) is read only when the socket
 * peer is one of the configured trusted proxies and the header holds a valid IPv4 or IPv6 literal; in every other
 * case the socket peer address is used, so a client that reaches the origin directly can never choose its own
 * lockout, throttle or audit key.
 */
@Component
public class ClientIpResolver {

	private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
	private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");

	private final String headerName;
	private final List<IpAddressMatcher> trustedProxies;

	public ClientIpResolver(ClientIpProperties properties) {
		this.headerName = properties.header();
		this.trustedProxies = properties.trustedProxies().stream().map(String::strip)
			.filter((range) -> !range.isEmpty()).map(IpAddressMatcher::new).toList();
	}

	/**
	 * Returns the client IP for a request.
	 *
	 * @param request the incoming request
	 * @return the normalized address from the configured header when the peer is a trusted proxy and the value is
	 * valid, otherwise the remote address
	 */
	public String resolve(HttpServletRequest request) {
		String peer = request.getRemoteAddr();
		if (!isTrustedProxy(peer)) {
			return peer;
		}
		String candidate = parseLiteral(request.getHeader(headerName));
		return candidate != null ? candidate : peer;
	}

	private boolean isTrustedProxy(String peer) {
		if (trustedProxies.isEmpty() || peer == null) {
			return false;
		}
		return trustedProxies.stream().anyMatch((matcher) -> matcher.matches(peer));
	}

	private static String parseLiteral(String headerValue) {
		if (headerValue == null) {
			return null;
		}
		String candidate = headerValue.trim();
		if (!IPV4.matcher(candidate).matches() && !IPV6.matcher(candidate).matches()) {
			return null;
		}
		try {
			// Both patterns only admit numeric literals, so this never triggers a DNS lookup.
			return InetAddress.getByName(candidate).getHostAddress();
		} catch (UnknownHostException invalidLiteral) {
			return null;
		}
	}
}
