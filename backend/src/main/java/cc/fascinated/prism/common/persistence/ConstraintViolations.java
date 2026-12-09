package cc.fascinated.prism.common.persistence;

import cc.fascinated.prism.common.exception.ApiException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

/**
 * Tells which database constraint a {@link DataIntegrityViolationException} broke, so a service can turn one known
 * unique violation into its conflict and let every other violation surface as an internal error.
 */
public final class ConstraintViolations {

	/**
	 * Checks whether the violation was caused by the named constraint.
	 *
	 * @param exception the failure thrown by the repository
	 * @param constraintName the constraint's name in the schema, e.g. {@code orgs_slug_key}
	 * @return {@code true} only when the database reported exactly that constraint
	 */
	public static boolean violates(DataIntegrityViolationException exception, String constraintName) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation
				&& constraintName.equals(violation.getConstraintName())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Turns a violation of one known unique constraint into a 409, leaving every other violation untouched.
	 *
	 * @param exception the failure thrown by the repository
	 * @param constraintName the unique constraint's name in the schema
	 * @param code the stable problem code of the conflict
	 * @param detail the problem detail shown to the caller
	 * @return a 409 {@link ApiException} when that constraint was broken, otherwise {@code exception} itself, ready to throw
	 */
	public static RuntimeException conflictOrSelf(DataIntegrityViolationException exception, String constraintName,
		String code, String detail) {
		if (violates(exception, constraintName)) {
			return new ApiException(HttpStatus.CONFLICT, code, detail, exception);
		}
		return exception;
	}
}
