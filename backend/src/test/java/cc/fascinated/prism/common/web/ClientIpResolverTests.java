package cc.fascinated.prism.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpResolverTests {

	private static final String HEADER = "CF-Connecting-IP";

	private final ClientIpResolver resolver =
		new ClientIpResolver(new ClientIpProperties(HEADER, List.of("10.0.0.0/24", "2001:db8:ffff::/48")));

	private String resolve(String headerValue) {
		return resolve(resolver, "10.0.0.5", headerValue);
	}

	private static String resolve(ClientIpResolver resolver, String peer, String headerValue) {
		return resolver.resolve(request(peer, headerValue));
	}

	private static MockHttpServletRequest request(String peer, String headerValue) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr(peer);
		if (headerValue != null) {
			request.addHeader(HEADER, headerValue);
		}
		return request;
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({"203.0.113.7,203.0.113.7", "2001:db8::1,2001:db8:0:0:0:0:0:1"})
	void usesAValidHeaderAddress(String headerValue, String expected) {
		assertThat(resolve(headerValue)).isEqualTo(expected);
	}

	@ParameterizedTest(name = "[{0}]")
	@NullAndEmptySource
	@ValueSource(strings = {"not-an-ip", "example.com", "999.1.1.1", "1.2.3.4, 5.6.7.8"})
	void fallsBackToTheRemoteAddressWhenTheHeaderIsMissingOrNotAnAddress(String headerValue) {
		assertThat(resolve(headerValue)).isEqualTo("10.0.0.5");
	}

	static Stream<Arguments> headerIgnoredFor() {
		return Stream.of(
			Arguments.of(List.of("10.0.0.0/24", "2001:db8:ffff::/48"), "198.51.100.9"),
			Arguments.of(List.of(), "10.0.0.5"));
	}

	@ParameterizedTest(name = "trusted proxies {0}, peer {1}")
	@MethodSource("headerIgnoredFor")
	void ignoresTheHeaderUnlessThePeerIsATrustedProxy(List<String> trustedProxies, String peer) {
		ClientIpResolver resolverForProxies = new ClientIpResolver(new ClientIpProperties(HEADER, trustedProxies));
		assertThat(resolve(resolverForProxies, peer, "203.0.113.7")).isEqualTo(peer);
	}

	@Test
	void trustsHeaderFromIpv6Proxy() {
		assertThat(resolve(resolver, "2001:db8:ffff::1", "203.0.113.7")).isEqualTo("203.0.113.7");
	}

	@ParameterizedTest(name = "peer {0}, header {1}")
	@CsvSource({"10.0.0.5,,", "198.51.100.9,203.0.113.7,", "10.0.0.5,203.0.113.7,203.0.113.7"})
	void forwardedAddressIsOnlyReadFromATrustedPeer(String peer, String headerValue, String expected) {
		assertThat(resolver.resolveForwarded(request(peer, headerValue))).isEqualTo(Optional.ofNullable(expected));
	}
}
