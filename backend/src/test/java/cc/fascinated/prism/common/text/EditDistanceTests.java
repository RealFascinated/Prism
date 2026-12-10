package cc.fascinated.prism.common.text;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EditDistanceTests {

	@Test
	void countsSingleEdits() {
		assertThat(EditDistance.between("purchase", "purchase")).isZero();
		assertThat(EditDistance.between("purchse", "purchase")).isEqualTo(1);
		assertThat(EditDistance.between("kitten", "sitting")).isEqualTo(3);
		assertThat(EditDistance.between("", "abc")).isEqualTo(3);
	}

	@Test
	void ignoresCase() {
		assertThat(EditDistance.between("Purchase", "purchase")).isZero();
	}
}
