package cc.fascinated.prism.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IpLiteralsTests {

	@Test
	void acceptsStrictIpv4AndCanonicalizesIpv6() {
		assertThat(IpLiterals.parse("203.0.113.7")).contains("203.0.113.7");
		assertThat(IpLiterals.parse("2001:DB8::1")).contains("2001:db8:0:0:0:0:0:1");
	}

	@Test
	void rejectsLeadingZeroOctetsAndOutOfRangeValues() {
		assertThat(IpLiterals.parse("203.000.113.7")).isEmpty();
		assertThat(IpLiterals.parse("256.0.0.1")).isEmpty();
	}

	@Test
	void rejectsHostnamesAndDecoratedText() {
		assertThat(IpLiterals.parse("localhost")).isEmpty();
		assertThat(IpLiterals.parse(" 203.0.113.7 ")).contains("203.0.113.7");
		assertThat(IpLiterals.parse("203.0.113.7:443")).isEmpty();
		assertThat(IpLiterals.parse("[2001:db8::1]")).isEmpty();
	}

	@Test
	void parseAddressReturnsNothingForInvalidText() {
		assertThat(IpLiterals.parseAddress("not an ip")).isEmpty();
		assertThat(IpLiterals.parseAddress("8.8.8.8")).isPresent();
	}
}
