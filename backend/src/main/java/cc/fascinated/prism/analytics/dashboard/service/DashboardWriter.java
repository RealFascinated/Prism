package cc.fascinated.prism.analytics.dashboard.service;

import cc.fascinated.prism.analytics.dashboard.repository.DashboardRepository;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

/**
 * The version-checked dashboard update that the dashboard and revision services both perform, so a duplicate name and
 * a stale version are reported the same way from either path.
 */
final class DashboardWriter {

	/**
	 * Updates a dashboard only if it is still at the version the caller read.
	 *
	 * @param dashboardRepository the repository that performs the write
	 * @param dashboardId the dashboard
	 * @param projectId the project the dashboard belongs to
	 * @param expectedVersion the version the caller read
	 * @param name the new name
	 * @param definition the new definition as JSON text
	 * @param definitionVersion the schema version of the definition
	 * @param now the time of the change
	 * @param conflictDetail what the caller is told when the dashboard has changed since it was read
	 * @throws ApiException 409 {@code name_taken} or {@code version_conflict}
	 */
	static void updateIfVersion(DashboardRepository dashboardRepository, UUID dashboardId, UUID projectId,
		int expectedVersion, String name, String definition, int definitionVersion, Instant now, String conflictDetail) {
		int updated;
		try {
			updated = dashboardRepository.updateIfVersion(dashboardId, projectId, expectedVersion, name, definition,
				definitionVersion, now);
		} catch (DataIntegrityViolationException exception) {
			throw DashboardErrors.nameTakenOrRethrow(exception);
		}
		if (updated == 0) {
			throw new ApiException(HttpStatus.CONFLICT, "version_conflict", conflictDetail);
		}
	}
}
