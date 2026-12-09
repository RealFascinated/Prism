package cc.fascinated.prism.identity.auth.repository;

import cc.fascinated.prism.identity.auth.model.UserTokenKind;
import cc.fascinated.prism.identity.auth.model.UserTokenRow;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface UserTokenRepository extends JpaRepository<UserTokenRow, UUID> {

	@Query("SELECT t FROM UserTokenRow t WHERE t.tokenHash = :tokenHash AND t.kind = :kind")
	Optional<UserTokenRow> findByHashAndKind(byte[] tokenHash, UserTokenKind kind);

	/**
	 * Removes every token of the kind a user holds, so a newly issued one is the only one that works.
	 *
	 * @param userId the user
	 * @param kind the token kind
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("DELETE FROM UserTokenRow t WHERE t.userId = :userId AND t.kind = :kind")
	void deleteAllOfUser(UUID userId, UserTokenKind kind);

	/**
	 * Marks a token used if it is still unused and unexpired, in one statement so two requests cannot both win.
	 *
	 * @param id the token row
	 * @param now the current time
	 * @return 1 when this call used the token, 0 when it was already used or has expired
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE UserTokenRow t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL AND t.expiresAt > :now")
	int markUsed(UUID id, Instant now);
}
