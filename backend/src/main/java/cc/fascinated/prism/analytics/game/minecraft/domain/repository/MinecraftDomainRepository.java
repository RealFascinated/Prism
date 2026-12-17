package cc.fascinated.prism.analytics.game.minecraft.domain.repository;

import cc.fascinated.prism.analytics.game.minecraft.domain.model.MinecraftDomainRow;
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
 * Reads and writes {@code minecraft_domains}. Every read and write is qualified by project, and every change is guarded
 * by the revision the caller last read, so two editors cannot overwrite each other.
 */
public interface MinecraftDomainRepository extends JpaRepository<MinecraftDomainRow, UUID> {

	/**
	 * Finds one of a project's domain labels.
	 *
	 * @param projectId the project
	 * @param domainId the label's ID
	 * @return the label, empty when the project has no such label
	 */
	@Query("SELECT d FROM MinecraftDomainRow d WHERE d.projectId = :projectId AND d.id = :domainId")
	Optional<MinecraftDomainRow> findOfProject(@Param("projectId") UUID projectId, @Param("domainId") UUID domainId);

	/**
	 * Lists a project's domain labels in host order.
	 *
	 * @param projectId the project
	 * @param pageable the bound on the number of labels returned
	 * @return the labels, at most the page size
	 */
	@Query("SELECT d FROM MinecraftDomainRow d WHERE d.projectId = :projectId ORDER BY d.host, d.id")
	List<MinecraftDomainRow> listOfProject(@Param("projectId") UUID projectId, Pageable pageable);

	/**
	 * Changes a label's display name and notes in one statement, only when it is still at the expected revision.
	 *
	 * @param projectId the project
	 * @param domainId the label's ID
	 * @param expectedRevision the revision the caller read
	 * @param displayName the new display name, or {@code null}
	 * @param notes the new notes, or {@code null}
	 * @param updatedAt the server time of the write
	 * @return 1 when the label was changed, 0 when it is missing or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftDomainRow d SET d.displayName = :displayName, d.notes = :notes, "
		+ "d.revision = d.revision + 1, d.updatedAt = :updatedAt "
		+ "WHERE d.projectId = :projectId AND d.id = :domainId AND d.revision = :expectedRevision")
	int updateOfProject(@Param("projectId") UUID projectId, @Param("domainId") UUID domainId,
		@Param("expectedRevision") long expectedRevision, @Param("displayName") String displayName,
		@Param("notes") String notes, @Param("updatedAt") Instant updatedAt);

	/**
	 * Removes a label, only when it is still at the expected revision. The host's facts are untouched.
	 *
	 * @param projectId the project
	 * @param domainId the label's ID
	 * @param expectedRevision the revision the caller read
	 * @return 1 when the label was removed, 0 when it is missing or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("DELETE FROM MinecraftDomainRow d WHERE d.projectId = :projectId AND d.id = :domainId "
		+ "AND d.revision = :expectedRevision")
	int deleteOfProject(@Param("projectId") UUID projectId, @Param("domainId") UUID domainId,
		@Param("expectedRevision") long expectedRevision);
}
