package cc.fascinated.prism.tenancy.project.repository;

import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.tenancy.org.model.OrgMemberRow;
import cc.fascinated.prism.tenancy.org.model.OrgRow;
import cc.fascinated.prism.tenancy.project.dto.ProjectAccessLookup;
import cc.fascinated.prism.tenancy.project.dto.ProjectListing;
import cc.fascinated.prism.tenancy.project.dto.ProjectResponse;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberRow;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface ProjectRepository extends JpaRepository<ProjectRow, UUID> {

	/**
	 * Locks a project's row until the transaction ends, so two writers that check a per-project limit run one at a time.
	 *
	 * @param projectId the project
	 * @return the locked project row, empty when it does not exist
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT p FROM ProjectRow p WHERE p.id = :projectId")
	Optional<ProjectRow> findByIdForUpdate(@Param("projectId") UUID projectId);

	/**
	 * Lists every project of an org by name.
	 */
	@Query("SELECT p FROM ProjectRow p WHERE p.orgId = :orgId ORDER BY p.name, p.id")
	List<ProjectRow> findAllOfOrg(@Param("orgId") UUID orgId);

	/**
	 * Lists the projects of an org that a user was explicitly added to, with the user's role in each.
	 */
	@Query("""
		SELECT new cc.fascinated.prism.tenancy.project.dto.ProjectResponse(p.id, p.orgId, p.slug, p.name, p.type,
			p.retentionDays, m.role, p.createdAt, p.archivedAt, p.iconUpdatedAt)
		FROM ProjectRow p JOIN ProjectMemberRow m ON m.id.projectId = p.id
		WHERE p.orgId = :orgId AND m.id.userId = :userId
		ORDER BY p.name, p.id""")
	List<ProjectResponse> findMemberProjectsOfOrg(@Param("orgId") UUID orgId, @Param("userId") UUID userId);

	/**
	 * Reads a project together with the caller's org role, project role and instance role in one round trip, so an
	 * access check needs no further queries. It runs without a transaction of its own: one statement needs none, and
	 * {@code BEGIN} and {@code COMMIT} would be two more round trips on every request.
	 *
	 * @param userId the caller
	 * @return the lookup, empty when the project does not exist
	 */
	@Transactional(propagation = Propagation.SUPPORTS)
	@Query("""
		SELECT new cc.fascinated.prism.tenancy.project.dto.ProjectAccessLookup(p, om.role, pm.role, o.system, u.role)
		FROM ProjectRow p
		JOIN OrgRow o ON o.id = p.orgId
		LEFT JOIN OrgMemberRow om ON om.id.orgId = p.orgId AND om.id.userId = :userId
		LEFT JOIN ProjectMemberRow pm ON pm.id.projectId = p.id AND pm.id.userId = :userId
		LEFT JOIN UserRow u ON u.id = :userId
		WHERE p.id = :projectId""")
	Optional<ProjectAccessLookup> findAccessLookup(@Param("projectId") UUID projectId, @Param("userId") UUID userId);

	/**
	 * Lists every project a user has a role in, with the facts needed to resolve the role, ordered by org name and
	 * project name. The rows are exactly those {@code AccessService.findProjectRole} gives a role: every project of
	 * an org the user manages, the projects an org member was added to, and the system project for instance admins.
	 *
	 * @param userId the caller
	 * @param managerRoles the org roles that are admins of every project of their org
	 */
	@Query("""
		SELECT new cc.fascinated.prism.tenancy.project.dto.ProjectListing(p, o.name, om.role, pm.role, o.system, u.role)
		FROM ProjectRow p
		JOIN OrgRow o ON o.id = p.orgId
		LEFT JOIN OrgMemberRow om ON om.id.orgId = p.orgId AND om.id.userId = :userId
		LEFT JOIN ProjectMemberRow pm ON pm.id.projectId = p.id AND pm.id.userId = :userId
		LEFT JOIN UserRow u ON u.id = :userId
		WHERE om.role IN :managerRoles
			OR (om.role IS NOT NULL AND pm.role IS NOT NULL)
			OR (om.role IS NULL AND o.system = true AND u.role = cc.fascinated.prism.identity.user.UserRole.ADMIN)
		ORDER BY o.name, p.name, p.id""")
	List<ProjectListing> findListingsOfUser(@Param("userId") UUID userId,
		@Param("managerRoles") Collection<OrgRole> managerRoles);

	/**
	 * Clears a project's icon marker.
	 */
	@Transactional
	@Modifying(clearAutomatically = true)
	@Query(nativeQuery = true, value = "UPDATE projects SET icon_updated_at = NULL WHERE id = :projectId")
	void clearIcon(UUID projectId);

	@Query("SELECT p.id AS id, p.registryCompletedThrough AS completedThrough FROM ProjectRow p "
		+ "WHERE p.archivedAt IS NULL ORDER BY p.id")
	List<RegistryRefreshTarget> findRegistryRefreshTargets();

	@Query("SELECT p.id AS id, p.registryCompletedThrough AS completedThrough FROM ProjectRow p WHERE p.id = :projectId")
	Optional<RegistryRefreshTarget> findRegistryRefreshTarget(UUID projectId);

	@Transactional
	@Modifying
	@Query("UPDATE ProjectRow p SET p.registryCompletedThrough = :completedThrough WHERE p.id = :projectId "
		+ "AND (p.registryCompletedThrough IS NULL OR p.registryCompletedThrough < :completedThrough)")
	void advanceRegistryWatermark(UUID projectId, Instant completedThrough);

	interface RegistryRefreshTarget {
		UUID getId();
		Instant getCompletedThrough();
	}

	/**
	 * Reads the current retention of a live project.
	 *
	 * @return the retention in days, empty when the project is gone or being deleted
	 */
	@Query("SELECT p.retentionDays FROM ProjectRow p WHERE p.id = :projectId")
	Optional<Integer> findRetentionDays(@Param("projectId") UUID projectId);

	/**
	 * Lists the ids of every project of an org, including those already being deleted. Native, because the entity
	 * mapping hides projects being deleted.
	 */
	@Query(nativeQuery = true, value = "SELECT id FROM projects WHERE org_id = :orgId")
	List<UUID> findAllIdsOfOrg(UUID orgId);

	/**
	 * Reads when the deletion of a project was requested.
	 *
	 * @return the request time, empty when the project is gone or not marked for deletion
	 */
	@Query(nativeQuery = true, value = "SELECT deletion_requested_at FROM projects WHERE id = :projectId AND deletion_requested_at IS NOT NULL")
	Optional<Instant> findDeletionRequestedAt(UUID projectId);

	/**
	 * Marks every project of an org that is not already marked for deletion.
	 *
	 * @param now the request time
	 * @return the number of projects marked
	 */
	@Transactional
	@Modifying(clearAutomatically = true)
	@Query(nativeQuery = true, value = "UPDATE projects SET deletion_requested_at = :now WHERE org_id = :orgId AND deletion_requested_at IS NULL")
	int requestDeletionOfOrg(UUID orgId, Instant now);

	/**
	 * Removes a project that is marked for deletion; its members, keys and dashboards go with it by cascade.
	 *
	 * @return 1 if removed, 0 if it was already gone or not marked
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM projects WHERE id = :projectId AND deletion_requested_at IS NOT NULL")
	int deleteRequestedProject(UUID projectId);

	/**
	 * Creates a project in an org unless the slug is already used there.
	 *
	 * @param slug the project slug
	 * @param name the display name
	 * @param retentionDays days to keep events
	 * @param now the creation time
	 * @return 1 if created, 0 if the org already has a project with this slug
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO projects (org_id, slug, name, retention_days, created_at)
		VALUES (:orgId, :slug, :name, :retentionDays, :now) ON CONFLICT (org_id, slug) DO NOTHING""")
	int insertIfAbsent(UUID orgId, String slug, String name, int retentionDays, Instant now);

	/**
	 * Finds the project that holds Prism's own metrics: the one in the instance-owned org.
	 *
	 * @return the project, empty before it was created
	 */
	@Query("SELECT p FROM ProjectRow p WHERE p.orgId = (SELECT o.id FROM OrgRow o WHERE o.system = true)")
	Optional<ProjectRow> findSystemProject();
}
