package cc.fascinated.prism.identity.token.repository;

import cc.fascinated.prism.identity.token.model.AccessTokenRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface AccessTokenRepository extends JpaRepository<AccessTokenRow, UUID> {

	Optional<AccessTokenRow> findByTokenHash(String tokenHash);

	@Query("SELECT t FROM AccessTokenRow t WHERE t.userId = :userId ORDER BY t.createdAt DESC, t.id")
	List<AccessTokenRow> findAllOfUser(UUID userId);

	@Query("SELECT t FROM AccessTokenRow t WHERE t.id = :tokenId AND t.userId = :userId")
	Optional<AccessTokenRow> findOfUser(UUID tokenId, UUID userId);

	long countByUserId(UUID userId);

	boolean existsByUserIdAndName(UUID userId, String name);

	/**
	 * Stamps {@code last_used_at} unless another request already did within the interval. The condition lives in the
	 * statement so concurrent requests cannot both write.
	 *
	 * @param tokenId     the token to stamp
	 * @param now         the new value
	 * @param staleBefore only a token last used before this instant (or never) is stamped
	 * @return 1 if stamped, 0 if the token was fresh
	 */
	@Transactional
	@Modifying
	@Query("UPDATE AccessTokenRow t SET t.lastUsedAt = :now WHERE t.id = :tokenId AND (t.lastUsedAt IS NULL OR t.lastUsedAt < :staleBefore)")
	int touchLastUsed(UUID tokenId, Instant now, Instant staleBefore);
}
