package cc.fascinated.prism.tenancy.org.repository;

import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.tenancy.org.dto.OrgMemberResponse;
import cc.fascinated.prism.tenancy.org.dto.OrgResponse;
import cc.fascinated.prism.tenancy.org.model.OrgMemberId;
import cc.fascinated.prism.tenancy.org.model.OrgMemberRow;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.org.model.OrgRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface OrgMemberRepository extends JpaRepository<OrgMemberRow, OrgMemberId> {

	/**
	 * Reads a user's role in an org that still exists. It runs without a transaction of its own: one statement needs
	 * none, and {@code BEGIN} and {@code COMMIT} would be two more round trips on every request.
	 *
	 * @return the role, empty when the org is missing or the user is not a member
	 */
	@Transactional(propagation = Propagation.SUPPORTS)
	@Query("SELECT m.role FROM OrgMemberRow m JOIN OrgRow o ON o.id = m.id.orgId WHERE m.id.orgId = :orgId AND m.id.userId = :userId")
	Optional<OrgRole> findRole(@Param("orgId") UUID orgId, @Param("userId") UUID userId);

	@Query("SELECT COUNT(m) FROM OrgMemberRow m WHERE m.id.orgId = :orgId AND m.role = :role")
	long countByOrgAndRole(@Param("orgId") UUID orgId, @Param("role") OrgRole role);

	@Query("""
		SELECT new cc.fascinated.prism.tenancy.org.dto.OrgResponse(o.id, o.slug, o.name, m.role, o.createdAt)
		FROM OrgMemberRow m JOIN OrgRow o ON o.id = m.id.orgId
		WHERE m.id.userId = :userId
		ORDER BY o.name, o.id""")
	List<OrgResponse> findOrgsOfUser(@Param("userId") UUID userId);

	@Query("""
		SELECT new cc.fascinated.prism.tenancy.org.dto.OrgMemberResponse(u.id, u.email, u.displayName, m.role, m.createdAt)
		FROM OrgMemberRow m JOIN UserRow u ON u.id = m.id.userId
		WHERE m.id.orgId = :orgId
		ORDER BY m.createdAt, u.id""")
	List<OrgMemberResponse> findMembersOfOrg(@Param("orgId") UUID orgId);

	@Query("""
		SELECT new cc.fascinated.prism.tenancy.org.dto.OrgMemberResponse(u.id, u.email, u.displayName, m.role, m.createdAt)
		FROM OrgMemberRow m JOIN UserRow u ON u.id = m.id.userId
		WHERE m.id.orgId = :orgId AND m.id.userId = :userId""")
	Optional<OrgMemberResponse> findMemberOfOrg(@Param("orgId") UUID orgId, @Param("userId") UUID userId);

	/**
	 * Whether an address belongs to a member of the org. The email is cast to {@code citext} explicitly, because pgjdbc
	 * sends the parameter as {@code varchar}, which would make the comparison case-sensitive.
	 *
	 * @param email the address, in any letter case
	 */
	@Query(nativeQuery = true, value = """
		SELECT EXISTS (SELECT 1 FROM org_members m JOIN users u ON u.id = m.user_id
		WHERE m.org_id = :orgId AND u.email = CAST(:email AS citext))""")
	boolean existsByEmail(@Param("orgId") UUID orgId, @Param("email") String email);
}
