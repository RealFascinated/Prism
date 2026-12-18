package cc.fascinated.prism.analytics.clickhouse.rebuild;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and moves the state of the {@code events} rebuild. Every transition is one atomic statement guarded by the
 * phase it leaves, so a repeated or concurrent step changes nothing.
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
	 * Marks a slice as started, so a crash before {@link #finishSlice} makes the next run discard its rows.
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE EventsRebuildRow r SET r.sliceOpen = TRUE, r.updatedAt = CURRENT_TIMESTAMP WHERE r.id = 1")
	void openSlice();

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
