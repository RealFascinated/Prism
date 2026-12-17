package cc.fascinated.prism.analytics.game.minecraft.vote.repository;

import cc.fascinated.prism.analytics.game.minecraft.vote.model.MinecraftVoteSiteRow;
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
 * Reads and writes {@code minecraft_vote_sites}. Every read and write is qualified by project, and every change is guarded
 * by the revision the caller last read, so two editors cannot overwrite each other.
 */
public interface MinecraftVoteSiteRepository extends JpaRepository<MinecraftVoteSiteRow, UUID> {

	/**
	 * Finds one of a project's vote sites.
	 *
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @return the site, empty when the project has no such site
	 */
	@Query("SELECT v FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.id = :siteId")
	Optional<MinecraftVoteSiteRow> findOfProject(@Param("projectId") UUID projectId, @Param("siteId") UUID siteId);

	/**
	 * Lists a project's vote sites by name.
	 *
	 * @param projectId the project
	 * @param pageable the bound on the number of sites returned
	 * @return the sites, at most the page size
	 */
	@Query("SELECT v FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId ORDER BY v.name, v.id")
	List<MinecraftVoteSiteRow> listOfProject(@Param("projectId") UUID projectId, Pageable pageable);

	/**
	 * Counts a project's vote sites, for the per-project limit.
	 *
	 * @param projectId the project
	 * @return the number of sites the project configures
	 */
	@Query("SELECT COUNT(v) FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId")
	long countOfProject(@Param("projectId") UUID projectId);

	/**
	 * Finds the configured sites that the given names identify, with one lookup for the whole batch.
	 *
	 * @param projectId the project
	 * @param sites the site names to look up
	 * @return the matching sites, a subset of the given names
	 */
	@Query("SELECT v FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.site IN :sites")
	List<MinecraftVoteSiteRow> findBySites(@Param("projectId") UUID projectId, @Param("sites") Collection<String> sites);

	/**
	 * Changes a site's name, reporter and enabled flag in one statement, only when it is still at the expected revision.
	 *
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @param expectedRevision the revision the caller read
	 * @param name the new label
	 * @param reporterId the server that forwards the site's votes
	 * @param enabled whether the site's votes are accepted
	 * @param updatedAt the server time of the write
	 * @return 1 when the site was changed, 0 when it is missing or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftVoteSiteRow v SET v.name = :name, v.reporterId = :reporterId, v.enabled = :enabled, "
		+ "v.revision = v.revision + 1, v.updatedAt = :updatedAt "
		+ "WHERE v.projectId = :projectId AND v.id = :siteId AND v.revision = :expectedRevision")
	int updateOfProject(@Param("projectId") UUID projectId, @Param("siteId") UUID siteId,
		@Param("expectedRevision") long expectedRevision, @Param("name") String name,
		@Param("reporterId") UUID reporterId, @Param("enabled") boolean enabled, @Param("updatedAt") Instant updatedAt);

	/**
	 * Removes a site, only when it is still at the expected revision.
	 *
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @param expectedRevision the revision the caller read
	 * @return 1 when the site was removed, 0 when it is missing or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("DELETE FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.id = :siteId "
		+ "AND v.revision = :expectedRevision")
	int deleteOfProject(@Param("projectId") UUID projectId, @Param("siteId") UUID siteId,
		@Param("expectedRevision") long expectedRevision);

	/**
	 * Removes every site a server reports, when the server is deleted.
	 *
	 * @param projectId the project
	 * @param reporterId the deleted server
	 * @return the number of sites removed
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("DELETE FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.reporterId = :reporterId")
	int deleteOfReporter(@Param("projectId") UUID projectId, @Param("reporterId") UUID reporterId);
}
