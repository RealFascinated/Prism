package cc.fascinated.prism.analytics.game.minecraft.domain.repository;

import cc.fascinated.prism.analytics.game.minecraft.domain.model.MinecraftDomainRow;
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
 * Reads and writes {@code minecraft_domains}, the project's join domain list. Every read and write is qualified by
 * project, and every change is guarded by the revision the caller last read, so two editors cannot overwrite each other.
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
	 * Counts a project's join domains, for the per-project limit.
	 *
	 * @param projectId the project
	 * @return the number of domains the project lists
	 */
	@Query("SELECT COUNT(d) FROM MinecraftDomainRow d WHERE d.projectId = :projectId")
	long countOfProject(@Param("projectId") UUID projectId);

	/**
	 * Finds which of the given hosts a project lists.
	 *
	 * @param projectId the project
	 * @param hosts the normalised hosts to check
	 * @return the hosts the project lists, a subset of {@code hosts}
	 */
	@Query("SELECT d.host FROM MinecraftDomainRow d WHERE d.projectId = :projectId AND d.host IN :hosts")
	List<String> findListedHosts(@Param("projectId") UUID projectId, @Param("hosts") Collection<String> hosts);

	/**
	 * Changes a domain's host, display name and notes in one statement, only when it is still at the expected revision.
	 * A host that another domain of the project already lists violates the unique key and fails the statement.
	 *
	 * @param projectId the project
	 * @param domainId the domain's ID
	 * @param expectedRevision the revision the caller read
	 * @param host the normalised host
	 * @param displayName the new display name, or {@code null}
	 * @param notes the new notes, or {@code null}
	 * @param updatedAt the server time of the write
	 * @return 1 when the domain was changed, 0 when it is missing or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftDomainRow d SET d.host = :host, d.displayName = :displayName, d.notes = :notes, "
		+ "d.revision = d.revision + 1, d.updatedAt = :updatedAt "
		+ "WHERE d.projectId = :projectId AND d.id = :domainId AND d.revision = :expectedRevision")
	int updateOfProject(@Param("projectId") UUID projectId, @Param("domainId") UUID domainId,
		@Param("expectedRevision") long expectedRevision, @Param("host") String host,
		@Param("displayName") String displayName, @Param("notes") String notes, @Param("updatedAt") Instant updatedAt);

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
