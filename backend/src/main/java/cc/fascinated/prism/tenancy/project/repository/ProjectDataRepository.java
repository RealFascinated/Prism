package cc.fascinated.prism.tenancy.project.repository;

import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The Postgres data a project wipe removes or resets, and nothing else. Each statement is scoped by the project id and
 * must run in one transaction together with the others, so a failed wipe leaves no half-removed definitions behind.
 * The Minecraft server and vote site registrations are kept, so the vote sites' reporters stay valid.
 */
public interface ProjectDataRepository extends Repository<ProjectRow, UUID> {

	/**
	 * Removes the event names of a project, which the registry scan rebuilds from the events that remain.
	 *
	 * @param projectId the project
	 */
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM event_definitions WHERE project_id = :projectId")
	void deleteEventDefinitions(@Param("projectId") UUID projectId);

	/**
	 * Removes the property keys of a project, which the registry scan rebuilds from the events that remain.
	 *
	 * @param projectId the project
	 */
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM property_definitions WHERE project_id = :projectId")
	void deletePropertyDefinitions(@Param("projectId") UUID projectId);

	/**
	 * Removes the metric kinds of a project, which ingest registers again from the points that arrive.
	 *
	 * @param projectId the project
	 */
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM metric_kinds WHERE project_id = :projectId")
	void deleteMetricKinds(@Param("projectId") UUID projectId);

	/**
	 * Removes the usage totals of a project.
	 *
	 * @param projectId the project
	 */
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM project_usage WHERE project_id = :projectId")
	void deleteUsage(@Param("projectId") UUID projectId);

	/**
	 * Removes the actor traits of a project.
	 *
	 * @param projectId the project
	 */
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM actor_traits WHERE project_id = :projectId")
	void deleteActorTraits(@Param("projectId") UUID projectId);

	/**
	 * Removes the counts over the actors of a project.
	 *
	 * @param projectId the project, fenced by the caller
	 */
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM actor_tiles WHERE build IN "
		+ "(SELECT unnest(ARRAY[build, job_generation]) FROM actor_kinds WHERE project_id = :projectId)")
	void deleteActorTiles(@Param("projectId") UUID projectId);

	/**
	 * Removes the running sessions of the actors of a project.
	 *
	 * @param projectId the project, fenced by the caller
	 */
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM actor_live WHERE build IN "
		+ "(SELECT unnest(ARRAY[build, job_generation]) FROM actor_kinds WHERE project_id = :projectId)")
	void deleteLiveSessions(@Param("projectId") UUID projectId);

	/**
	 * Resets the build state of every actor kind of a project while keeping its rules. A waiting edit is promoted to the
	 * rules as a publication would. Everything the kinds were built from is gone, so they start again as new kinds.
	 *
	 * @param projectId the project, fenced by the caller
	 */
	@Modifying
	@Query(nativeQuery = true, value = """
		UPDATE actor_kinds
		SET rules = COALESCE(pending_rules, rules), pending_rules = NULL, published_revision = 0, build = 0, generation = 0,
			recent_generations = '{}', job_generation = NULL, readable_from = 0, floor_day = NULL, ingest_cursor = 0,
			voided_revisions = '{}', receipt_until = NULL, built_at = NULL, history_from = NULL
		WHERE project_id = :projectId""")
	void resetActorKindBuildState(@Param("projectId") UUID projectId);

	/**
	 * Clears the registry watermark, so the next registry refresh scans the project's remaining events from the start of
	 * its initial lookback.
	 *
	 * @param projectId the project
	 */
	@Modifying
	@Query(nativeQuery = true, value = "UPDATE projects SET registry_completed_through = NULL WHERE id = :projectId")
	void resetRegistryWatermark(@Param("projectId") UUID projectId);
}
