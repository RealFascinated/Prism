package cc.fascinated.prism.common.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

/**
 * Resolves the real client IP. The configured header (default {@code CF-Connecting-IP}) is read only when the socket
 * peer is one of the configured trusted proxies and the header holds a valid IPv4 or IPv6 literal. Lockout, throttle and
 * audit keys fall back to the socket address so a client that reaches the origin directly can still be keyed; callers
 * that must never see the socket address (browser geography) use {@link #resolveForwarded}.
 */
@Component
public class ClientIpResolver {

	private final String headerName;
	private final List<IpAddressMatcher> trustedProxies;

	public ClientIpResolver(ClientIpProperties properties) {
		this.headerName = properties.header();
		this.trustedProxies = properties.trustedProxies().stream().map(String::strip)
			.filter((range) -> !range.isEmpty()).map(IpAddressMatcher::new).toList();
	}

	/**
	 * Returns the client IP for a request, falling back to the socket address.
	 *
	 * @param request the incoming request
	 * @return the forwarded address when {@link #resolveForwarded} has one, otherwise the remote address
	 */
	public String resolve(HttpServletRequest request) {
		return resolveForwarded(request).orElseGet(request::getRemoteAddr);
	}

	/**
	 * Returns the forwarded client IP only when it can be trusted. The socket address is never returned.
	 *
	 * @param request the incoming request
	 * @return the normalized address from the configured header, or empty when the header is absent or invalid or the
	 *         socket peer is not a trusted proxy
	 */
	public Optional<String> resolveForwarded(HttpServletRequest request) {
		if (!isTrustedProxy(request.getRemoteAddr())) {
			return Optional.empty();
		}
		return IpLiterals.parse(request.getHeader(headerName));
	}

	private boolean isTrustedProxy(String peer) {
		if (trustedProxies.isEmpty() || peer == null) {
			return false;
		}
		return trustedProxies.stream().anyMatch((matcher) -> matcher.matches(peer));
	}
}
