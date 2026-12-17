package cc.fascinated.prism.analytics.dashboard.repository;

import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionSummaryResponse;
import cc.fascinated.prism.analytics.dashboard.model.DashboardRevisionRow;
import cc.fascinated.prism.identity.user.UserRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface DashboardRevisionRepository extends JpaRepository<DashboardRevisionRow, UUID> {

	/**
	 * Finds the number of a dashboard's newest revision. Callers that add one to it hold the dashboard row's lock (they
	 * have just updated it), so two saves cannot take the same number.
	 *
	 * @param dashboardId the dashboard
	 * @return the newest revision number, 0 when there is none
	 */
	@Query("SELECT COALESCE(MAX(r.revisionNumber), 0) FROM DashboardRevisionRow r WHERE r.dashboardId = :dashboardId")
	int latestNumber(UUID dashboardId);

	/**
	 * Lists revisions newest first without their definitions.
	 *
	 * @param dashboardId the dashboard
	 * @param before only revisions with a lower number than this
	 * @param page the page size
	 */
	@Query("""
		SELECT new cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionSummaryResponse(r.revisionNumber,
			r.name, r.createdAt, u.id, u.displayName, u.email, r.restoredFromNumber, r.source)
		FROM DashboardRevisionRow r LEFT JOIN UserRow u ON u.id = r.createdBy
		WHERE r.dashboardId = :dashboardId AND r.revisionNumber < :before
		ORDER BY r.revisionNumber DESC""")
	List<DashboardRevisionSummaryResponse> findSummaries(UUID dashboardId, int before, Pageable page);

	@Query("""
		SELECT r FROM DashboardRevisionRow r WHERE r.dashboardId = :dashboardId AND r.revisionNumber = :revisionNumber""")
	Optional<DashboardRevisionRow> findOfDashboard(UUID dashboardId, int revisionNumber);

	/**
	 * Reads one revision with its author.
	 *
	 * @param dashboardId the dashboard
	 * @param revisionNumber the revision
	 * @return the revision without its definition; the definition is read from the row
	 */
	@Query("""
		SELECT new cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionSummaryResponse(r.revisionNumber,
			r.name, r.createdAt, u.id, u.displayName, u.email, r.restoredFromNumber, r.source)
		FROM DashboardRevisionRow r LEFT JOIN UserRow u ON u.id = r.createdBy
		WHERE r.dashboardId = :dashboardId AND r.revisionNumber = :revisionNumber""")
	Optional<DashboardRevisionSummaryResponse> findSummary(UUID dashboardId, int revisionNumber);

	/**
	 * Deletes a dashboard's revisions up to and including a number, the ones past the retention.
	 *
	 * @param dashboardId the dashboard
	 * @param upToNumber the highest revision number to delete
	 */
	@Transactional
	@Modifying
	@Query("DELETE FROM DashboardRevisionRow r WHERE r.dashboardId = :dashboardId AND r.revisionNumber <= :upToNumber")
	void deleteUpTo(UUID dashboardId, int upToNumber);

	/**
	 * Lists the revisions stored in an older definition format.
	 *
	 * @param currentVersion the schema version stored revisions must have
	 */
	@Query("SELECT r FROM DashboardRevisionRow r WHERE r.definitionVersion < :currentVersion ORDER BY r.id")
	List<DashboardRevisionRow> findBelowDefinitionVersion(int currentVersion);

	/**
	 * Stores a migrated definition. Does nothing when another instance already migrated the row.
	 *
	 * @param revisionId the revision row
	 * @param previousDefinitionVersion the definition version that was read
	 * @param definition the migrated definition as JSON text
	 * @param definitionVersion the schema version of the migrated definition
	 * @return 1 if updated, 0 if the row changed or is gone
	 */
	@Transactional
	@Modifying(clearAutomatically = true)
	@Query("""
		UPDATE DashboardRevisionRow r SET r.definition = :definition, r.definitionVersion = :definitionVersion
		WHERE r.id = :revisionId AND r.definitionVersion = :previousDefinitionVersion""")
	int migrateDefinition(UUID revisionId, int previousDefinitionVersion, String definition, int definitionVersion);
}
