package cc.fascinated.prism.analytics.actor.repository;

import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorKindRules;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads and writes {@code actor_kinds}. Every write is scoped by project and, for edits, guarded by the revision the
 * caller loaded, so a stale or concurrent edit changes nothing.
 */
public interface ActorKindRepository extends JpaRepository<ActorKindRow, UUID>, IngestKindLookup {

	/**
	 * Lists every kind a project has enabled, ordered by kind name.
	 *
	 * @param projectId the project
	 * @return the kinds, empty when none is enabled
	 */
	@Query("SELECT k FROM ActorKindRow k WHERE k.projectId = :projectId ORDER BY k.kind")
	List<ActorKindRow> findAllOfProject(@Param("projectId") UUID projectId);

	/**
	 * Reads one kind of a project.
	 *
	 * @param projectId the project
	 * @param kind the kind name
	 * @return the kind, empty when the project has not enabled it
	 */
	@Query("SELECT k FROM ActorKindRow k WHERE k.projectId = :projectId AND k.kind = :kind")
	Optional<ActorKindRow> findOfProject(@Param("projectId") UUID projectId, @Param("kind") String kind);

	/**
	 * Reads the published rules of several kinds of a project in one query.
	 *
	 * @param projectId the project
	 * @param kinds the kind names to read
	 * @return the rules of the kinds the project has enabled among the names
	 */
	@Query("SELECT new cc.fascinated.prism.analytics.actor.model.ActorKindRules(k.kind, k.rules, k.fenced) "
		+ "FROM ActorKindRow k WHERE k.projectId = :projectId AND k.kind IN :kinds")
	List<ActorKindRules> findRulesOfKinds(@Param("projectId") UUID projectId, @Param("kinds") Collection<String> kinds);

	/**
	 * Enables a kind at revision 1 unless the project already has one. Two concurrent enables of the same kind insert
	 * one row; the loser gets 0 and reports a conflict.
	 *
	 * @param projectId the project
	 * @param kind the kind name
	 * @param rules the published rules as JSON text
	 * @return 1 when the kind was enabled, 0 when it already existed
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = "INSERT INTO actor_kinds (project_id, kind, rules) VALUES (:projectId, :kind, CAST(:rules AS jsonb)) "
		+ "ON CONFLICT (project_id, kind) DO NOTHING", nativeQuery = true)
	int insertIfAbsent(@Param("projectId") UUID projectId, @Param("kind") String kind, @Param("rules") String rules);

	/**
	 * Tells whether any kind of a project is fenced, which stops ingest and publication for the project.
	 *
	 * @param projectId the project
	 * @return {@code true} when a kind of the project is fenced
	 */
	boolean existsByProjectIdAndFencedTrue(UUID projectId);

	/**
	 * Fences every kind of a project and bumps each epoch, so a publication that read the old epoch is rejected. Kinds
	 * already fenced are left alone, which makes a retried fence a no-op.
	 *
	 * @param projectId the project
	 * @return the number of kinds fenced by this call
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE ActorKindRow k SET k.fenced = TRUE, k.epoch = k.epoch + 1 "
		+ "WHERE k.projectId = :projectId AND k.fenced = FALSE")
	int fenceProject(@Param("projectId") UUID projectId);

	/**
	 * Lifts the fence of every kind of a project and bumps each epoch, so a publication that started under the fence is
	 * rejected rather than resumed.
	 *
	 * @param projectId the project
	 * @return the number of kinds unfenced by this call
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE ActorKindRow k SET k.fenced = FALSE, k.epoch = k.epoch + 1 "
		+ "WHERE k.projectId = :projectId AND k.fenced = TRUE")
	int unfenceProject(@Param("projectId") UUID projectId);

	/**
	 * Stages a new rules revision for an existing kind. It applies only when the revision still equals the one the caller
	 * loaded and no other edit is waiting, so the published rules never change here.
	 *
	 * @param projectId the project
	 * @param kind the kind name
	 * @param expectedRevision the revision the caller loaded
	 * @param rules the staged rules as JSON text
	 * @return 1 when the edit was staged, 0 when the revision is stale or an edit is already waiting
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE ActorKindRow k SET k.pendingRules = :rules, k.revision = k.revision + 1 "
		+ "WHERE k.projectId = :projectId AND k.kind = :kind AND k.revision = :expectedRevision "
		+ "AND k.pendingRules IS NULL")
	int stagePendingRules(@Param("projectId") UUID projectId, @Param("kind") String kind,
		@Param("expectedRevision") long expectedRevision, @Param("rules") String rules);

	/**
	 * Starts the rebuild of a kind over when one is already staged, so that data it has already read is read again.
	 *
	 * @param projectId the project
	 * @param kind the kind
	 * @return the number of kinds with a staged rebuild
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE ActorKindRow k SET k.epoch = k.epoch + 1 WHERE k.projectId = :projectId AND k.kind = :kind "
		+ "AND k.pendingRules IS NOT NULL")
	int restartStagedRebuild(@Param("projectId") UUID projectId, @Param("kind") String kind);
}
