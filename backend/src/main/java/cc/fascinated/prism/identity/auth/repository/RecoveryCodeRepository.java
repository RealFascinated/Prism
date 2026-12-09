package cc.fascinated.prism.identity.auth.repository;

import cc.fascinated.prism.identity.auth.model.RecoveryCodeRow;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RecoveryCodeRepository extends JpaRepository<RecoveryCodeRow, UUID> {

	@Query("SELECT c FROM RecoveryCodeRow c WHERE c.userId = :userId AND c.usedAt IS NULL")
	List<RecoveryCodeRow> findUnused(UUID userId);

	@Query("SELECT COUNT(c) FROM RecoveryCodeRow c WHERE c.userId = :userId AND c.usedAt IS NULL")
	long countUnused(UUID userId);

	/**
	 * Removes every recovery code of a user, used or not.
	 *
	 * @param userId the user
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("DELETE FROM RecoveryCodeRow c WHERE c.userId = :userId")
	void deleteAllOfUser(UUID userId);

	/**
	 * Marks a code used if it is still unused, in one statement so two requests cannot both spend it.
	 *
	 * @param id the code row
	 * @param now the current time
	 * @return 1 when this call spent the code, 0 when it was already used
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE RecoveryCodeRow c SET c.usedAt = :now WHERE c.id = :id AND c.usedAt IS NULL")
	int markUsed(UUID id, Instant now);
}
