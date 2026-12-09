package cc.fascinated.prism.identity.invite.repository;

import cc.fascinated.prism.identity.invite.model.InviteRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InviteRepository extends JpaRepository<InviteRow, UUID> {

	@Query("SELECT i FROM InviteRow i WHERE i.tokenHash = :tokenHash")
	Optional<InviteRow> findByTokenHash(@Param("tokenHash") byte[] tokenHash);

	@Query("SELECT i FROM InviteRow i WHERE i.id = :id AND i.orgId = :orgId AND i.acceptedAt IS NULL "
		+ "AND i.revokedAt IS NULL")
	Optional<InviteRow> findOpenOfOrg(@Param("orgId") UUID orgId, @Param("id") UUID id);

	@Query("SELECT i FROM InviteRow i WHERE i.orgId = :orgId AND i.acceptedAt IS NULL AND i.revokedAt IS NULL "
		+ "ORDER BY i.createdAt DESC, i.id")
	List<InviteRow> findAllOpenOfOrg(@Param("orgId") UUID orgId);

	/**
	 * Revokes the open invite of an email in an org, if any. The email is cast to {@code citext} explicitly, because
	 * pgjdbc sends the parameter as {@code varchar}, which would make the comparison case-sensitive.
	 *
	 * @param orgId the org
	 * @param email the address, in any letter case
	 * @param now the current time
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(nativeQuery = true, value = """
		UPDATE invites SET revoked_at = :now
		WHERE org_id = :orgId AND email = CAST(:email AS citext) AND accepted_at IS NULL AND revoked_at IS NULL""")
	void revokeOpenOfEmail(@Param("orgId") UUID orgId, @Param("email") String email, @Param("now") Instant now);

	/**
	 * Revokes an open invite of an org in one statement.
	 *
	 * @return 1 when revoked, 0 when there is no such open invite
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE InviteRow i SET i.revokedAt = :now WHERE i.id = :id AND i.orgId = :orgId AND i.acceptedAt IS NULL "
		+ "AND i.revokedAt IS NULL")
	int revoke(@Param("orgId") UUID orgId, @Param("id") UUID id, @Param("now") Instant now);

	/**
	 * Replaces the token and expiry of an open invite, which invalidates the old link.
	 *
	 * @return 1 when reissued, 0 when the invite is no longer open
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE InviteRow i SET i.tokenHash = :tokenHash, i.expiresAt = :expiresAt WHERE i.id = :id "
		+ "AND i.acceptedAt IS NULL AND i.revokedAt IS NULL")
	int reissue(@Param("id") UUID id, @Param("tokenHash") byte[] tokenHash, @Param("expiresAt") Instant expiresAt);

	/**
	 * Marks an invite accepted if it is still open and unexpired, in one statement so two requests cannot both win.
	 *
	 * @return 1 when this call accepted it, 0 otherwise
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE InviteRow i SET i.acceptedAt = :now WHERE i.id = :id AND i.acceptedAt IS NULL "
		+ "AND i.revokedAt IS NULL AND i.expiresAt > :now")
	int markAccepted(@Param("id") UUID id, @Param("now") Instant now);
}
