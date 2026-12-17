package cc.fascinated.prism.analytics.dashboard.repository;

import cc.fascinated.prism.analytics.dashboard.dto.DashboardSummaryResponse;
import cc.fascinated.prism.analytics.dashboard.model.DashboardRow;
import cc.fascinated.prism.analytics.dashboard.model.DashboardStarRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface DashboardRepository extends JpaRepository<DashboardRow, UUID> {

	/**
	 * Lists a project's dashboards without their definitions.
	 *
	 * @param projectId the project
	 * @param userId the user whose stars are reported
	 */
	@Query("""
		SELECT new cc.fascinated.prism.analytics.dashboard.dto.DashboardSummaryResponse(d.id, d.name,
			CASE WHEN EXISTS (SELECT 1 FROM DashboardStarRow s WHERE s.id.dashboardId = d.id AND s.id.userId = :userId)
				THEN true ELSE false END,
			d.version, d.updatedAt)
		FROM DashboardRow d
		WHERE d.projectId = :projectId
		ORDER BY d.name, d.id""")
	List<DashboardSummaryResponse> findSummariesOfProject(UUID projectId, UUID userId);

	/**
	 * Lists the definitions of all of a project's dashboards.
	 *
	 * @param projectId the project
	 */
	@Query("SELECT d.definition FROM DashboardRow d WHERE d.projectId = :projectId")
	List<String> findDefinitionsOfProject(UUID projectId);

	@Query("SELECT d FROM DashboardRow d WHERE d.id = :dashboardId AND d.projectId = :projectId")
	Optional<DashboardRow> findOfProject(UUID dashboardId, UUID projectId);

	@Query("""
		SELECT CASE WHEN EXISTS (SELECT 1 FROM DashboardStarRow s WHERE s.id.dashboardId = :dashboardId AND s.id.userId = :userId)
			THEN true ELSE false END""")
	boolean isStarredBy(UUID dashboardId, UUID userId);

	/**
	 * Replaces a dashboard's content when nobody changed it since the caller read it. The version check is part of
	 * the statement, so two concurrent saves cannot both win.
	 *
	 * @param dashboardId the dashboard
	 * @param projectId the project it must belong to
	 * @param expectedVersion the version the caller read
	 * @param name the new name
	 * @param definition the new validated definition as JSON text
	 * @param definitionVersion the schema version of the definition
	 * @param now the update time
	 * @return 1 if updated, 0 if the dashboard is gone or its version moved on
	 */
	@Transactional
	@Modifying(clearAutomatically = true)
	@Query("""
		UPDATE DashboardRow d SET d.name = :name, d.definition = :definition,
			d.definitionVersion = :definitionVersion, d.version = d.version + 1, d.updatedAt = :now
		WHERE d.id = :dashboardId AND d.projectId = :projectId AND d.version = :expectedVersion""")
	int updateIfVersion(UUID dashboardId, UUID projectId, int expectedVersion, String name,
		String definition, int definitionVersion, Instant now);

	/**
	 * Deletes a dashboard of a project.
	 *
	 * @param dashboardId the dashboard
	 * @param projectId the project it must belong to
	 * @return 1 if deleted, 0 if it does not exist in the project
	 */
	@Transactional
	@Modifying
	@Query("DELETE FROM DashboardRow d WHERE d.id = :dashboardId AND d.projectId = :projectId")
	int deleteOfProject(UUID dashboardId, UUID projectId);

	/**
	 * Lists the dashboards stored in an older definition format.
	 *
	 * @param currentVersion the schema version stored dashboards must have
	 */
	@Query("SELECT d FROM DashboardRow d WHERE d.definitionVersion < :currentVersion ORDER BY d.id")
	List<DashboardRow> findBelowDefinitionVersion(int currentVersion);

	/**
	 * Stores a migrated definition and bumps {@code version} like a save does, so open editors get a conflict instead
	 * of overwriting it. Does nothing when another instance already migrated the row.
	 *
	 * @param dashboardId the dashboard
	 * @param previousDefinitionVersion the definition version that was read
	 * @param definition the migrated definition as JSON text
	 * @param definitionVersion the schema version of the migrated definition
	 * @param now the update time
	 * @return 1 if updated, 0 if the row changed or is gone
	 */
	@Transactional
	@Modifying(clearAutomatically = true)
	@Query("""
		UPDATE DashboardRow d SET d.definition = :definition, d.definitionVersion = :definitionVersion,
			d.version = d.version + 1, d.updatedAt = :now
		WHERE d.id = :dashboardId AND d.definitionVersion = :previousDefinitionVersion""")
	int migrateDefinition(UUID dashboardId, int previousDefinitionVersion, String definition,
		int definitionVersion, Instant now);
}
