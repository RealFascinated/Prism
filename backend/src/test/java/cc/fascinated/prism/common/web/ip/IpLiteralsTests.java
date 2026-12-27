package cc.fascinated.prism.common.web.ip;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IpLiteralsTests {

	@ParameterizedTest(name = "{0}")
	@CsvSource({"203.0.113.7,203.0.113.7", "2001:DB8::1,2001:db8:0:0:0:0:0:1", "' 203.0.113.7 ',203.0.113.7",
		"203.000.113.7,", "256.0.0.1,", "localhost,", "203.0.113.7:443,", "'[2001:db8::1]',"})
	void parsesStrictLiteralsAndCanonicalizesIpv6(String input, String expected) {
		assertThat(IpLiterals.parse(input)).isEqualTo(Optional.ofNullable(expected));
	}
}
