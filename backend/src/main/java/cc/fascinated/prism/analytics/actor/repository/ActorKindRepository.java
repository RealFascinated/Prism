package cc.fascinated.prism.analytics.actor.repository;

import cc.fascinated.prism.analytics.actor.model.ActorBackfillTarget;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorKindRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads and writes {@code actor_kinds}. Every write is scoped by project and, for edits, guarded by the revision the
 * caller loaded, so a stale or concurrent edit changes nothing.
 */
public interface ActorKindRepository extends JpaRepository<ActorKindRow, UUID> {

	/**
	 * Lists every kind a project has enabled, ordered by kind name.
	 *
	 * @param projectId the project
	 * @return the kinds, empty when none is enabled
	 */
	@Query("SELECT k FROM ActorKindRow k WHERE k.projectId = :projectId ORDER BY k.kind")
	List<ActorKindRow> findAllOfProject(@Param("projectId") UUID projectId);

	/**
	 * Lists every enabled kind of a project that has not been deleted, with the project's retention.
	 *
	 * @return the backfill targets, ordered by project and kind
	 */
	@Query("SELECT new cc.fascinated.prism.analytics.actor.model.ActorBackfillTarget(k.projectId, k.kind, p.retentionDays) "
		+ "FROM ActorKindRow k, ProjectRow p WHERE p.id = k.projectId AND p.deletionRequestedAt IS NULL "
		+ "AND k.activityInstallPending = FALSE "
		+ "ORDER BY k.projectId, k.kind")
	List<ActorBackfillTarget> findBackfillTargets();

	/**
	 * Lists the kinds a build run should publish next. Only kinds of projects not marked for deletion and not fenced are
	 * listed. The least recently attempted kinds come first, so a quiet kind that publishes nothing still gives way to the
	 * others; the least recently built breaks ties.
	 *
	 * @param page the first page of candidates, sized to the most kinds one run publishes
	 * @return the candidate kinds, in the order they should be built
	 */
	@Query("SELECT k.projectId AS projectId, k.kind AS kind, k.receiptUntil AS receiptUntil, "
		+ "k.builtAt AS builtAt, k.publishedRevision AS publishedRevision, p.retentionDays AS retentionDays, "
		+ "CASE WHEN k.pendingRules IS NULL THEN false ELSE true END AS pendingEdit, "
		+ "k.activityInstallPending AS activityInstallPending, "
		+ "k.openActorsInitialized AS openActorsInitialized, "
		+ "function('jsonb_extract_path_text', k.rules, 'mode') AS mode "
		+ "FROM ActorKindRow k, ProjectRow p WHERE p.id = k.projectId AND p.deletionRequestedAt IS NULL "
		+ "AND k.fenced = FALSE ORDER BY k.lastAttemptedAt ASC NULLS FIRST, k.builtAt ASC NULLS FIRST, k.projectId, k.kind")
	List<BuildCandidate> findBuildCandidates(Pageable page);

	/**
	 * Records the whole run's attempts before publication so the next run considers other candidates first.
	 *
	 * @param projectIds the projects in candidate order
	 * @param kinds the matching kind names in candidate order
	 * @param attemptedAt the time of the attempt
	 */
	@Modifying
	@Query(value = """
		UPDATE actor_kinds AS kind SET last_attempted_at = :attemptedAt
		FROM unnest(CAST(:projectIds AS uuid[]), CAST(:kinds AS text[])) AS target(project_id, kind_name)
		WHERE kind.project_id = target.project_id AND kind.kind = target.kind_name""", nativeQuery = true)
	void markAttempted(UUID[] projectIds, String[] kinds, Instant attemptedAt);

	/**
	 * Advances the coverage of idle kinds in one statement, without a new revision because their sessions did not change.
	 * Each kind still has the receipt watermark, built time and unedited, unpending state the batch read.
	 *
	 * @param projectIds the projects in candidate order
	 * @param kinds the matching kind names
	 * @param expectedReceiptUntil the watermark each kind had when the batch read it
	 * @param newReceiptUntil the watermark each kind reaches, paired with {@code projectIds} and {@code kinds}
	 * @param builtAt the frozen build time
	 */
	@Modifying
	@Query(value = """
		UPDATE actor_kinds AS kind SET receipt_until = target.new_receipt_until, built_at = :builtAt
		FROM unnest(CAST(:projectIds AS uuid[]), CAST(:kinds AS text[]),
			CAST(:expectedReceiptUntil AS timestamptz[]), CAST(:newReceiptUntil AS timestamptz[]))
			AS target(project_id, kind_name, expected_receipt_until, new_receipt_until)
		WHERE kind.project_id = target.project_id AND kind.kind = target.kind_name
			AND kind.fenced = FALSE AND kind.pending_rules IS NULL AND kind.activity_install_pending = FALSE
			AND kind.open_actors_initialized = TRUE AND kind.built_at IS NOT NULL
			AND kind.receipt_until = target.expected_receipt_until""", nativeQuery = true)
	void advanceIdleWatermarks(UUID[] projectIds, String[] kinds, Instant[] expectedReceiptUntil,
		Instant[] newReceiptUntil, Instant builtAt);

	interface BuildCandidate {
		UUID getProjectId();
		String getKind();
		Instant getReceiptUntil();
		Instant getBuiltAt();
		long getPublishedRevision();
		int getRetentionDays();
		boolean isPendingEdit();
		boolean isActivityInstallPending();
		boolean isOpenActorsInitialized();

		/**
		 * The session mode of the published rules, by {@link ActorRules.Mode} name; {@code null} when the rules name none.
		 *
		 * @return the mode name of the published rules, or {@code null}
		 */
		String getMode();
	}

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
	 * Reads the published rules of several kinds of a project together with every fenced kind of it, so one query tells
	 * ingest both whether the project is fenced and the rules its batch needs. An empty list of names reads only the
	 * fenced kinds.
	 *
	 * @param projectId the project
	 * @param kinds the kind names to read
	 * @return the rules of the kinds the project has enabled among the names, plus every fenced kind
	 */
	@Query(value = """
		SELECT kind, CAST(rules AS text), fenced
		FROM actor_kinds
		WHERE project_id = :projectId AND (fenced OR kind = ANY(:kinds))
		""", nativeQuery = true)
	List<ActorKindRules> findRulesOfKindsOrFenced(@Param("projectId") UUID projectId,
		@Param("kinds") String[] kinds);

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
	 * Takes the publication lock of one kind for the rest of the current transaction, without waiting. The lock is
	 * Postgres's transaction-scoped advisory lock, so it does not block fences or revision updates on the kind's row.
	 *
	 * @param lockKey the kind's identity, {@code projectId:kind}
	 * @return whether the lock was taken; {@code false} when another publication of the kind holds it
	 */
	@Query(value = "SELECT pg_try_advisory_xact_lock(hashtextextended(CAST(:lockKey AS text), 0))", nativeQuery = true)
	boolean tryLockPublication(@Param("lockKey") String lockKey);

	/**
	 * Takes the publication lock of one kind for the rest of the current transaction. The key format lives here, so every
	 * publication of a kind contends for the same lock.
	 *
	 * @param projectId the project
	 * @param kind the kind name
	 * @return whether the lock was taken; {@code false} when another publication of the kind holds it
	 */
	default boolean tryLockPublication(UUID projectId, String kind) {
		return tryLockPublication(projectId + ":" + kind);
	}

	/**
	 * Advances a kind to a newly published revision. It applies only when the epoch, the rules revision and the published
	 * revision the caller read are still current, the receipt watermark is still the one it started from, and the kind is
	 * not fenced. An edit waiting for its rebuild is activated in the same statement. Coverage starts at the first history
	 * floor and never moves back.
	 *
	 * @param projectId the project
	 * @param kind the kind name
	 * @param epoch the epoch the caller read
	 * @param revision the rules revision the caller read
	 * @param expectedPublishedRevision the published revision the caller read
	 * @param expectedReceiptUntil the receipt watermark the caller read, or {@code null} before the first build
	 * @param publishedRevision the revision the publication wrote
	 * @param receiptUntil the new receipt watermark
	 * @param builtAt the build time the publication froze
	 * @param historyFrom the first instant the kind's history covers, used only when none is recorded yet
	 * @return 1 when the kind advanced, 0 when any guard failed and nothing changed
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = "UPDATE actor_kinds SET published_revision = :publishedRevision, receipt_until = :receiptUntil, "
		+ "built_at = :builtAt, history_from = COALESCE(history_from, CAST(:historyFrom AS timestamptz)), "
		+ "rules = COALESCE(pending_rules, rules), pending_rules = NULL, activity_install_pending = FALSE, "
	+ "open_actors_initialized = TRUE "
		+ "WHERE project_id = :projectId AND kind = :kind AND epoch = :epoch AND revision = :revision "
		+ "AND published_revision = :expectedPublishedRevision AND fenced = FALSE "
		+ "AND receipt_until IS NOT DISTINCT FROM CAST(:expectedReceiptUntil AS timestamptz)", nativeQuery = true)
	int advancePublication(@Param("projectId") UUID projectId, @Param("kind") String kind,
		@Param("epoch") long epoch, @Param("revision") long revision,
		@Param("expectedPublishedRevision") long expectedPublishedRevision,
		@Param("expectedReceiptUntil") Instant expectedReceiptUntil, @Param("publishedRevision") long publishedRevision,
		@Param("receiptUntil") Instant receiptUntil, @Param("builtAt") Instant builtAt,
		@Param("historyFrom") Instant historyFrom);
}
