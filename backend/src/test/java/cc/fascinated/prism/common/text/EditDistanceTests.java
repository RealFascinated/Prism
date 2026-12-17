package cc.fascinated.prism.common.text;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EditDistanceTests {

	@ParameterizedTest(name = "{0} -> {1} is {2}")
	@CsvSource({"purchase,purchase,0", "purchse,purchase,1", "kitten,sitting,3", "'',abc,3", "Purchase,purchase,0"})
	void countsEditsIgnoringCase(String left, String right, int distance) {
		assertThat(EditDistance.between(left, right)).isEqualTo(distance);
	}
}
