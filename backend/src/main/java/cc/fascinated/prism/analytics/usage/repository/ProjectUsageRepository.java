package cc.fascinated.prism.analytics.usage.repository;

import cc.fascinated.prism.analytics.usage.model.ProjectUsageId;
import cc.fascinated.prism.analytics.usage.model.ProjectUsageRow;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ProjectUsageRepository extends JpaRepository<ProjectUsageRow, ProjectUsageId> {

	/**
	 * Adds counts to each project's row for a day in one statement. Projects that no longer exist are skipped, so
	 * counters of a deleted project cannot fail the flush.
	 *
	 * @param day the UTC day the counts are attributed to
	 * @param projectIds the projects, one per position in the count arrays
	 * @param events events accepted per project
	 * @param rawBytes decompressed request body bytes per project
	 * @param batches ingest requests per project
	 * @param rejectedEvents events refused by validation per project
	 * @param metrics metric points accepted per project
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO project_usage (project_id, day, events, raw_bytes, batches, rejected_events, metrics)
		SELECT p.id, :day, delta.events, delta.raw_bytes, delta.batches, delta.rejected_events, delta.metrics
		FROM unnest(CAST(:projectIds AS uuid[]), CAST(:events AS bigint[]), CAST(:rawBytes AS bigint[]),
			CAST(:batches AS bigint[]), CAST(:rejectedEvents AS bigint[]), CAST(:metrics AS bigint[]))
			AS delta(project_id, events, raw_bytes, batches, rejected_events, metrics)
		JOIN projects p ON p.id = delta.project_id
		ON CONFLICT (project_id, day) DO UPDATE SET
			events = project_usage.events + EXCLUDED.events,
			raw_bytes = project_usage.raw_bytes + EXCLUDED.raw_bytes,
			batches = project_usage.batches + EXCLUDED.batches,
			rejected_events = project_usage.rejected_events + EXCLUDED.rejected_events,
			metrics = project_usage.metrics + EXCLUDED.metrics
		""")
	void addAll(@Param("day") LocalDate day, @Param("projectIds") UUID[] projectIds, @Param("events") long[] events,
		@Param("rawBytes") long[] rawBytes, @Param("batches") long[] batches,
		@Param("rejectedEvents") long[] rejectedEvents, @Param("metrics") long[] metrics);
}
