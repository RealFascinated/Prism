package cc.fascinated.prism.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class ConstraintViolationsTests {

	private static DataIntegrityViolationException violationOf(String constraintName) {
		return new DataIntegrityViolationException("boom",
			new ConstraintViolationException("boom", new SQLException("boom"),
				ConstraintViolationException.ConstraintKind.UNIQUE, constraintName));
	}

	@Test
	void matchesTheNamedConstraint() {
		assertThat(ConstraintViolations.violates(violationOf("orgs_slug_key"), "orgs_slug_key")).isTrue();
	}

	@Test
	void doesNotMatchAnotherConstraint() {
		assertThat(ConstraintViolations.violates(violationOf("orgs_pkey"), "orgs_slug_key")).isFalse();
	}

	@Test
	void doesNotMatchAViolationWithoutConstraintInformation() {
		assertThat(ConstraintViolations.violates(new DataIntegrityViolationException("boom"), "orgs_slug_key"))
			.isFalse();
	}
}
