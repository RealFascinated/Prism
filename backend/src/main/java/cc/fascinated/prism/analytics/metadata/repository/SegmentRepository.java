package cc.fascinated.prism.analytics.metadata.repository;

import cc.fascinated.prism.analytics.metadata.model.SegmentRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads and writes {@code saved_segments}. Every read and write is qualified by project, and every change is guarded by
 * the revision the caller last read, so two editors cannot overwrite each other.
 */
public interface SegmentRepository extends JpaRepository<SegmentRow, UUID> {

	/**
	 * Finds one of a project's segments.
	 *
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @return the segment, empty when the project has no such segment
	 */
	@Query("SELECT s FROM SegmentRow s WHERE s.projectId = :projectId AND s.id = :segmentId")
	Optional<SegmentRow> findOfProject(@Param("projectId") UUID projectId, @Param("segmentId") UUID segmentId);

	/**
	 * Lists a project's segments by name.
	 *
	 * @param projectId the project
	 * @param pageable the bound on the number of segments returned
	 * @return the segments, at most the page size
	 */
	@Query("SELECT s FROM SegmentRow s WHERE s.projectId = :projectId ORDER BY s.name, s.id")
	List<SegmentRow> listOfProject(@Param("projectId") UUID projectId, Pageable pageable);

	/**
	 * Counts a project's segments, for the per-project limit.
	 *
	 * @param projectId the project
	 * @return the number of segments the project holds
	 */
	@Query("SELECT COUNT(s) FROM SegmentRow s WHERE s.projectId = :projectId")
	long countOfProject(@Param("projectId") UUID projectId);

	/**
	 * Changes a segment's name and predicate in one statement, only when it is still at the expected revision.
	 * A name another segment of the project holds violates the unique key and fails the statement.
	 *
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @param expectedRevision the revision the caller read
	 * @param name the new name
	 * @param predicate the new predicate as JSON
	 * @param updatedAt the server time of the write
	 * @return 1 when the segment was changed, 0 when it is missing or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE SegmentRow s SET s.name = :name, s.predicate = :predicate, s.revision = s.revision + 1, "
		+ "s.updatedAt = :updatedAt "
		+ "WHERE s.projectId = :projectId AND s.id = :segmentId AND s.revision = :expectedRevision")
	int updateOfProject(@Param("projectId") UUID projectId, @Param("segmentId") UUID segmentId,
		@Param("expectedRevision") long expectedRevision, @Param("name") String name,
		@Param("predicate") String predicate, @Param("updatedAt") Instant updatedAt);

	/**
	 * Removes a segment, only when it is still at the expected revision.
	 *
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @param expectedRevision the revision the caller read
	 * @return 1 when the segment was removed, 0 when it is missing or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("DELETE FROM SegmentRow s WHERE s.projectId = :projectId AND s.id = :segmentId "
		+ "AND s.revision = :expectedRevision")
	int deleteOfProject(@Param("projectId") UUID projectId, @Param("segmentId") UUID segmentId,
		@Param("expectedRevision") long expectedRevision);
}
