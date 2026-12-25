package cc.fascinated.prism.analytics.clickhouse.rebuild;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and moves the state of the {@code events} rebuild. Every transition is one atomic statement guarded by the
 * phase it leaves, so a repeated or concurrent step changes nothing. The transitions run inside the transaction that
 * holds the rebuild lock (see {@link EventsRebuildService}), so a run that lost its lock cannot record progress; only
 * {@link #openSlice} commits on its own, because the slice must be visible before its rows are copied.
 */
public interface EventsRebuildRepository extends JpaRepository<EventsRebuildRow, Short> {

	/**
	 * Tells whether ingest is paused for the table swap.
	 *
	 * @return {@code true} while the pause is on
	 */
	@Query("SELECT r.ingestPaused FROM EventsRebuildRow r WHERE r.id = 1")
	boolean isIngestPaused();

	/**
	 * Reads the phase alone, which is all the guard around mutations needs.
	 *
	 * @return the current phase
	 */
	@Query("SELECT r.phase FROM EventsRebuildRow r WHERE r.id = 1")
	EventsRebuildPhase phase();

	/**
	 * Moves to a phase without changing anything else.
	 *
	 * @param from the phase the row must be in
	 * @param to the phase to move to
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.phase = :to, r.updatedAt = CURRENT_TIMESTAMP WHERE r.id = 1 AND r.phase = :from")
	void move(@Param("from") EventsRebuildPhase from, @Param("to") EventsRebuildPhase to);

	/**
	 * Starts the copy at the first row to copy.
	 *
	 * @param copiedUntil the instant the copy starts from; {@code null} when there is nothing to copy
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.phase = 'COPYING', r.copiedUntil = :copiedUntil, r.updatedAt = CURRENT_TIMESTAMP "
		+ "WHERE r.id = 1 AND r.phase = 'PENDING'")
	void startCopy(@Param("copiedUntil") Instant copiedUntil);

	/**
	 * Marks a slice as started, so a crash before {@link #finishSlice} makes the next run discard its rows. It commits in
	 * its own transaction, so other runs see the slice before any of its rows are copied, and it applies only when the
	 * row still holds the state the caller read. That makes it a compare-and-set: a run that read a state another run has
	 * since moved past opens nothing and copies nothing.
	 *
	 * @param phase the phase the caller read
	 * @param switchStep the switch step the caller read
	 * @param sliceOpen whether the caller read an open slice
	 * @param copiedUntil the watermark the caller read; {@code null} when nothing has been copied
	 * @return the rows changed: 1 when the slice was opened, 0 when the state had moved on
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	@Modifying
	@Query(value = "UPDATE events_rebuild SET slice_open = TRUE, updated_at = now() WHERE id = 1 AND phase = :phase "
		+ "AND switch_step = :switchStep AND slice_open = :sliceOpen "
		+ "AND COALESCE(copied_until, TIMESTAMPTZ 'epoch') = COALESCE(CAST(:copiedUntil AS timestamptz), TIMESTAMPTZ 'epoch')",
		nativeQuery = true)
	int openSlice(@Param("phase") String phase, @Param("switchStep") int switchStep, @Param("sliceOpen") boolean sliceOpen,
		@Param("copiedUntil") Instant copiedUntil);

	/**
	 * Records that every row received before an instant is copied and the open slice is finished.
	 *
	 * @param copiedUntil the new watermark
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.sliceOpen = FALSE, r.copiedUntil = :copiedUntil, r.updatedAt = CURRENT_TIMESTAMP "
		+ "WHERE r.id = 1")
	void finishSlice(@Param("copiedUntil") Instant copiedUntil);

	/**
	 * Closes the open slice of the last copy, which has no end, and moves on to the swap.
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.sliceOpen = FALSE, r.switchStep = 1, r.updatedAt = CURRENT_TIMESTAMP "
		+ "WHERE r.id = 1 AND r.phase = 'SWITCHING' AND r.switchStep = 0")
	void finishFinalSlice();

	/**
	 * Pauses ingest and moves from copying to pausing.
	 *
	 * @param pausedAt when the pause began
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.phase = 'PAUSING', r.ingestPaused = TRUE, r.pausedAt = :pausedAt, "
		+ "r.updatedAt = CURRENT_TIMESTAMP WHERE r.id = 1 AND r.phase = 'COPYING'")
	void pause(@Param("pausedAt") Instant pausedAt);

	/**
	 * Records that one more step of the swap finished.
	 *
	 * @param step the step that finished; the update applies only when it is the next one
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.switchStep = :step, r.updatedAt = CURRENT_TIMESTAMP "
		+ "WHERE r.id = 1 AND r.phase = 'SWITCHING' AND r.switchStep = :step - 1")
	void finishSwitchStep(@Param("step") int step);

	/**
	 * Resumes ingest and starts the comparison.
	 *
	 * @param switchedAt when ingest resumed on the new table
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.phase = 'VERIFYING', r.ingestPaused = FALSE, r.switchedAt = :switchedAt, "
		+ "r.updatedAt = CURRENT_TIMESTAMP WHERE r.id = 1 AND r.phase = 'SWITCHING'")
	void resume(@Param("switchedAt") Instant switchedAt);

	/**
	 * Marks the rebuild finished without a copy, for a database whose {@code events} table was empty or already has the
	 * new shape.
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.phase = 'DONE', r.updatedAt = CURRENT_TIMESTAMP WHERE r.id = 1 AND r.phase = 'PENDING'")
	void finishWithoutCopy();
}
