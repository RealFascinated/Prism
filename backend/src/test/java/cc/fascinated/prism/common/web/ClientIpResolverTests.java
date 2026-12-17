package cc.fascinated.prism.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpResolverTests {

	private static final String HEADER = "CF-Connecting-IP";

	private final ClientIpResolver resolver =
		new ClientIpResolver(new ClientIpProperties(HEADER, List.of("10.0.0.0/24", "2001:db8:ffff::/48")));

	private String resolve(String headerValue) {
		return resolve(resolver, "10.0.0.5", headerValue);
	}

	private static String resolve(ClientIpResolver resolver, String peer, String headerValue) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr(peer);
		if (headerValue != null) {
			request.addHeader(HEADER, headerValue);
		}
		return resolver.resolve(request);
	}

	@Test
	void usesValidIpv4Header() {
		assertThat(resolve("203.0.113.7")).isEqualTo("203.0.113.7");
	}

	@Test
	void usesValidIpv6Header() {
		assertThat(resolve("2001:db8::1")).isEqualTo("2001:db8:0:0:0:0:0:1");
	}

	@Test
	void malformedOrSpoofedValueFallsBackToRemoteAddress() {
		assertThat(resolve("not-an-ip")).isEqualTo("10.0.0.5");
		assertThat(resolve("example.com")).isEqualTo("10.0.0.5");
		assertThat(resolve("999.1.1.1")).isEqualTo("10.0.0.5");
		assertThat(resolve("1.2.3.4, 5.6.7.8")).isEqualTo("10.0.0.5");
		assertThat(resolve("")).isEqualTo("10.0.0.5");
	}

	@Test
	void absentHeaderFallsBackToRemoteAddress() {
		assertThat(resolve(null)).isEqualTo("10.0.0.5");
	}

	@Test
	void ignoresHeaderFromUntrustedPeer() {
		assertThat(resolve(resolver, "198.51.100.9", "203.0.113.7")).isEqualTo("198.51.100.9");
	}

	@Test
	void ignoresHeaderWhenNoTrustedProxyIsConfigured() {
		ClientIpResolver untrusting = new ClientIpResolver(new ClientIpProperties(HEADER, List.of()));
		assertThat(resolve(untrusting, "10.0.0.5", "203.0.113.7")).isEqualTo("10.0.0.5");
	}

	@Test
	void trustsHeaderFromIpv6Proxy() {
		assertThat(resolve(resolver, "2001:db8:ffff::1", "203.0.113.7")).isEqualTo("203.0.113.7");
	}

	@Test
	void forwardedResolutionIsEmptyWithoutHeader() {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("10.0.0.5");
		assertThat(resolver.resolveForwarded(request)).isEmpty();
	}

	@Test
	void forwardedResolutionIsEmptyForUntrustedPeer() {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("198.51.100.9");
		request.addHeader(HEADER, "203.0.113.7");
		assertThat(resolver.resolveForwarded(request)).isEmpty();
	}

	@Test
	void forwardedResolutionReturnsHeaderFromTrustedPeer() {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("10.0.0.5");
		request.addHeader(HEADER, "203.0.113.7");
		assertThat(resolver.resolveForwarded(request)).contains("203.0.113.7");
	}
}
