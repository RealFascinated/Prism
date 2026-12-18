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
	@Query("SELECT v FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.id = :siteId "
		+ "AND v.removedAt IS NULL")
	Optional<MinecraftVoteSiteRow> findOfProject(@Param("projectId") UUID projectId, @Param("siteId") UUID siteId);

	/**
	 * Finds the row for a site name, including a removed site's tombstone.
	 *
	 * @param projectId the project
	 * @param site the site name votes arrive with
	 * @return the row, empty when the project has never had the site
	 */
	@Query("SELECT v FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.site = :site")
	Optional<MinecraftVoteSiteRow> findAnyByProjectAndSite(@Param("projectId") UUID projectId,
		@Param("site") String site);

	/**
	 * Lists a project's vote sites by name.
	 *
	 * @param projectId the project
	 * @param pageable the bound on the number of sites returned
	 * @return the sites, at most the page size
	 */
	@Query("SELECT v FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.removedAt IS NULL "
		+ "ORDER BY v.name, v.id")
	List<MinecraftVoteSiteRow> listOfProject(@Param("projectId") UUID projectId, Pageable pageable);

	/**
	 * Counts a project's vote sites, for the per-project limit.
	 *
	 * @param projectId the project
	 * @return the number of sites the project configures
	 */
	@Query("SELECT COUNT(v) FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.removedAt IS NULL")
	long countOfProject(@Param("projectId") UUID projectId);

	/**
	 * Finds the configured sites that the given names identify, with one lookup for the whole batch.
	 *
	 * @param projectId the project
	 * @param sites the site names to look up
	 * @return the matching sites, a subset of the given names
	 */
	@Query("SELECT v FROM MinecraftVoteSiteRow v WHERE v.projectId = :projectId AND v.site IN :sites "
		+ "AND v.removedAt IS NULL")
	List<MinecraftVoteSiteRow> findBySites(@Param("projectId") UUID projectId, @Param("sites") Collection<String> sites);

	/**
	 * Adds a site first seen in a vote, unless the project already has a row for that site name, including a removed
	 * site's tombstone. The unique key makes concurrent votes for the same missing site store one row.
	 *
	 * @param projectId the project
	 * @param site the site name votes arrive with
	 * @param name the default label, the site name
	 * @param reporterId the server that reported the vote
	 * @param now the server time of the write
	 * @return 1 when the site was added, 0 when a row for the site already exists
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
		INSERT INTO minecraft_vote_sites (project_id, revision, updated_at, site, name, enabled, reporter_id)
		VALUES (:projectId, 1, :now, :site, :name, true, :reporterId)
		ON CONFLICT (project_id, site) DO NOTHING
		""", nativeQuery = true)
	int registerFromVote(@Param("projectId") UUID projectId, @Param("site") String site, @Param("name") String name,
		@Param("reporterId") UUID reporterId, @Param("now") Instant now);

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
		+ "WHERE v.projectId = :projectId AND v.id = :siteId AND v.revision = :expectedRevision "
		+ "AND v.removedAt IS NULL")
	int updateOfProject(@Param("projectId") UUID projectId, @Param("siteId") UUID siteId,
		@Param("expectedRevision") long expectedRevision, @Param("name") String name,
		@Param("reporterId") UUID reporterId, @Param("enabled") boolean enabled, @Param("updatedAt") Instant updatedAt);

	/**
	 * Removes a site, keeping its row as a tombstone so later votes do not add it again. Only a site still at the
	 * expected revision that has not been removed can be removed.
	 *
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @param expectedRevision the revision the caller read
	 * @param now the server time of the write
	 * @return 1 when the site was removed, 0 when it is missing, already removed or its revision moved on
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftVoteSiteRow v SET v.removedAt = :now, v.updatedAt = :now, v.revision = v.revision + 1 "
		+ "WHERE v.projectId = :projectId AND v.id = :siteId AND v.revision = :expectedRevision "
		+ "AND v.removedAt IS NULL")
	int deleteOfProject(@Param("projectId") UUID projectId, @Param("siteId") UUID siteId,
		@Param("expectedRevision") long expectedRevision, @Param("now") Instant now);

	/**
	 * Adds a removed site back through an explicit add.
	 *
	 * @param projectId the project
	 * @param siteId the removed site's ID
	 * @param name the label
	 * @param reporterId the server that forwards the site's votes
	 * @param enabled whether the site's votes are accepted
	 * @param updatedAt the server time of the write
	 * @return 1 when the site was added back, 0 when it is not a removed site of the project
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftVoteSiteRow v SET v.name = :name, v.reporterId = :reporterId, v.enabled = :enabled, "
		+ "v.removedAt = NULL, v.revision = v.revision + 1, v.updatedAt = :updatedAt "
		+ "WHERE v.projectId = :projectId AND v.id = :siteId AND v.removedAt IS NOT NULL")
	int reviveOfProject(@Param("projectId") UUID projectId, @Param("siteId") UUID siteId, @Param("name") String name,
		@Param("reporterId") UUID reporterId, @Param("enabled") boolean enabled, @Param("updatedAt") Instant updatedAt);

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
