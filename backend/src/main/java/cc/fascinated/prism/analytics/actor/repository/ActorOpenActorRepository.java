package cc.fascinated.prism.analytics.actor.repository;

import cc.fascinated.prism.analytics.actor.model.ActorKey;
import cc.fascinated.prism.analytics.actor.model.ActorOpenActorRow;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads and writes the open or pending actor set of each published kind. The rows belong to the publication
 * transaction, so a rolled-back publication leaves the previous set untouched.
 */
public interface ActorOpenActorRepository extends JpaRepository<ActorOpenActorRow, ActorKey> {

	/**
	 * Lists the actors of one kind that currently have an open or pending session, ordered by actor ID.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @return the open actor IDs
	 */
	@Query("SELECT a.actorId FROM ActorOpenActorRow a WHERE a.projectId = :projectId AND a.actorKind = :actorKind "
		+ "ORDER BY a.actorId")
	List<String> findOpenActorIds(@Param("projectId") UUID projectId, @Param("actorKind") String actorKind);

	/**
	 * Lists the kinds among the projects that currently have at least one open or pending actor, as
	 * {@code projectId:kind} keys. Used by the idle precheck so an open kind is never skipped.
	 *
	 * @param projectIds the projects to check
	 * @return the keys of the kinds with open actors
	 */
	@Query(value = "SELECT DISTINCT project_id, actor_kind FROM actor_open_actors WHERE project_id IN :projectIds",
		nativeQuery = true)
	List<Object[]> findOpenKinds(@Param("projectIds") Collection<UUID> projectIds);

	/**
	 * Records actors whose newest published version has an open or pending session.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @param actorIds the open actor IDs
	 */
	@Modifying
	@Query(value = "INSERT INTO actor_open_actors (project_id, actor_kind, actor_id) "
		+ "SELECT :projectId, :actorKind, actor_id FROM unnest(CAST(:actorIds AS text[])) AS actor_id "
		+ "ON CONFLICT (project_id, actor_kind, actor_id) DO NOTHING", nativeQuery = true)
	void addOpen(@Param("projectId") UUID projectId, @Param("actorKind") String actorKind,
		@Param("actorIds") String[] actorIds);

	/**
	 * Removes actors whose newest published version has no open or pending session.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @param actorIds the actor IDs to remove
	 */
	@Modifying
	@Query(value = "DELETE FROM actor_open_actors WHERE project_id = :projectId AND actor_kind = :actorKind "
		+ "AND actor_id = ANY(CAST(:actorIds AS text[]))", nativeQuery = true)
	void removeOpen(@Param("projectId") UUID projectId, @Param("actorKind") String actorKind,
		@Param("actorIds") String[] actorIds);
}
