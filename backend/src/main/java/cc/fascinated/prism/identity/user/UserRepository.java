package cc.fascinated.prism.identity.user;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<UserRow, UUID> {

	/**
	 * Looks a user up by email. pgjdbc sends the parameter as {@code varchar}, so it is cast to {@code citext}
	 * explicitly: that keeps the comparison case-insensitive and lets the unique index serve it.
	 *
	 * @param email the address, in any letter case
	 * @return the matching user, if any
	 */
	@Query(value = "SELECT * FROM users WHERE email = CAST(:email AS citext)", nativeQuery = true)
	Optional<UserRow> findByEmail(@Param("email") String email);

	/**
	 * Takes a transaction-scoped advisory lock, serialising concurrent callers until the transaction ends.
	 *
	 * @param key the application-chosen lock key
	 * @return always 1; the lock call itself returns void, which Hibernate cannot map
	 */
	@Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(:key)) AS acquired", nativeQuery = true)
	int acquireAdvisoryLock(@Param("key") long key);

	/**
	 * Whether the user exists and has not been disabled.
	 *
	 * @param id the user id
	 * @return {@code true} when the user may still use the API
	 */
	@Query("SELECT COUNT(u) > 0 FROM UserRow u WHERE u.id = :id AND u.disabledAt IS NULL")
	boolean existsActiveById(@Param("id") UUID id);

	/**
	 * Records an accepted TOTP time step if it is newer than the last accepted one, in one statement so two requests
	 * cannot both use the same code.
	 *
	 * @param id the user id
	 * @param counter the time step the code belongs to
	 * @return 1 when the step was newer and is now recorded, 0 when it is a replay
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = "UPDATE users SET totp_last_counter = :counter WHERE id = :id "
		+ "AND (totp_last_counter IS NULL OR totp_last_counter < :counter)", nativeQuery = true)
	int advanceTotpCounter(@Param("id") UUID id, @Param("counter") long counter);

	/**
	 * Forgets the last accepted TOTP time step, for a new or removed secret.
	 *
	 * @param id the user id
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = "UPDATE users SET totp_last_counter = NULL WHERE id = :id", nativeQuery = true)
	void resetTotpCounter(@Param("id") UUID id);

	/**
	 * Whether the user holds the instance-level ADMIN role.
	 *
	 * @param id the user id
	 */
	@Query("SELECT COUNT(u) > 0 FROM UserRow u WHERE u.id = :id AND u.role = cc.fascinated.prism.identity.user.UserRole.ADMIN")
	boolean isAdmin(@Param("id") UUID id);
}
