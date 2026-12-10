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
	 * Adds counts to a project's row for a day. A project that no longer exists is skipped, so counters of a deleted
	 * project cannot fail the flush.
	 *
	 * @param projectId the project
	 * @param day the UTC day the counts are attributed to
	 * @param events events accepted
	 * @param rawBytes decompressed request body bytes
	 * @param batches ingest requests
	 * @param rejectedEvents events refused by validation
	 * @param metrics metric points accepted
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO project_usage (project_id, day, events, raw_bytes, batches, rejected_events, metrics)
		SELECT p.id, :day, :events, :rawBytes, :batches, :rejectedEvents, :metrics FROM projects p WHERE p.id = :projectId
		ON CONFLICT (project_id, day) DO UPDATE SET
			events = project_usage.events + EXCLUDED.events,
			raw_bytes = project_usage.raw_bytes + EXCLUDED.raw_bytes,
			batches = project_usage.batches + EXCLUDED.batches,
			rejected_events = project_usage.rejected_events + EXCLUDED.rejected_events,
			metrics = project_usage.metrics + EXCLUDED.metrics""")
	void add(@Param("projectId") UUID projectId, @Param("day") LocalDate day, @Param("events") long events,
		@Param("rawBytes") long rawBytes, @Param("batches") long batches,
		@Param("rejectedEvents") long rejectedEvents, @Param("metrics") long metrics);
}
