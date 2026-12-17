package cc.fascinated.prism.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataIntegrityViolationException;

class ConstraintViolationsTests {

	private static DataIntegrityViolationException violationOf(String constraintName) {
		return new DataIntegrityViolationException("boom",
			new ConstraintViolationException("boom", new SQLException("boom"),
				ConstraintViolationException.ConstraintKind.UNIQUE, constraintName));
	}

	static Stream<Arguments> violations() {
		return Stream.of(
			Arguments.of(violationOf("orgs_slug_key"), "orgs_slug_key", true),
			Arguments.of(violationOf("orgs_pkey"), "orgs_slug_key", false),
			Arguments.of(new DataIntegrityViolationException("boom"), "orgs_slug_key", false));
	}

	@ParameterizedTest
	@MethodSource("violations")
	void matchesOnlyTheNamedConstraint(DataIntegrityViolationException violation, String constraintName,
		boolean expected) {
		assertThat(ConstraintViolations.violates(violation, constraintName)).isEqualTo(expected);
	}
}
