package cc.fascinated.prism.analytics.dashboard.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

/**
 * The failure cases the dashboard and revision services share, so a dashboard that is gone or a duplicate name is
 * reported the same way whichever service noticed it.
 */
final class DashboardErrors {

	/**
	 * The exception for a dashboard that is not in the project the caller may use.
	 *
	 * @return a 404 {@code dashboard_not_found} exception
	 */
	static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "dashboard_not_found", "Dashboard not found");
	}

	/**
	 * Turns a write that broke the per-project name constraint into its conflict, letting every other violation through
	 * as it was.
	 *
	 * @param exception the failure thrown by the repository
	 * @return the exception to throw
	 */
	static RuntimeException nameTakenOrRethrow(DataIntegrityViolationException exception) {
		return ConstraintViolations.conflictOrSelf(exception, "dashboards_project_id_name_key", "name_taken",
			"A dashboard with this name already exists");
	}
}
