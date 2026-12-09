package cc.fascinated.prism.tenancy.org.repository;

import cc.fascinated.prism.tenancy.org.model.OrgRow;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface OrgRepository extends JpaRepository<OrgRow, UUID> {

	/**
	 * Loads an org and locks its row until the transaction ends, so concurrent membership changes to the same org
	 * run one at a time and the last-owner check cannot race.
	 *
	 * @param id the org id
	 * @return the locked org, if it exists
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT o FROM OrgRow o WHERE o.id = :id")
	Optional<OrgRow> findByIdForUpdate(@Param("id") UUID id);

	/**
	 * Whether the org exists and is marked for deletion.
	 *
	 * @param orgId the org
	 */
	@Query(nativeQuery = true, value = "SELECT EXISTS (SELECT 1 FROM orgs WHERE id = :orgId AND deletion_requested_at IS NOT NULL)")
	boolean isDeletionRequested(UUID orgId);

	/**
	 * Removes an org that is marked for deletion and has no projects left, in one statement so a project cannot
	 * appear in between.
	 *
	 * @param orgId the org
	 * @return 1 if removed, 0 if projects remain or the org is gone or not marked
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		DELETE FROM orgs WHERE id = :orgId AND deletion_requested_at IS NOT NULL
			AND NOT EXISTS (SELECT 1 FROM projects WHERE org_id = :orgId)""")
	int deleteRequestedOrgWithoutProjects(UUID orgId);

	/**
	 * Creates the instance-owned org unless one exists already. Race-safe: a concurrent insert or a taken slug leaves
	 * the table unchanged.
	 *
	 * @param slug the slug of the system org
	 * @param name its display name
	 * @param now the creation time
	 * @return 1 if created, 0 if the system org or the slug already exists
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO orgs (slug, name, system, created_at) VALUES (:slug, :name, true, :now)
		ON CONFLICT DO NOTHING""")
	int insertSystemOrgIfAbsent(String slug, String name, Instant now);

	/**
	 * Finds the instance-owned org.
	 *
	 * @return its id, empty before it was created
	 */
	@Query("SELECT o.id FROM OrgRow o WHERE o.system = true")
	Optional<UUID> findSystemOrgId();

	/**
	 * Whether an org is the instance-owned one.
	 *
	 * @param orgId the org
	 */
	@Query("SELECT COUNT(o) > 0 FROM OrgRow o WHERE o.id = :orgId AND o.system = true")
	boolean isSystem(UUID orgId);
}
