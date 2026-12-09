package cc.fascinated.prism.identity.user;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account lookups and creation. Authentication and setup flows live in the {@code auth} feature and use this.
 */
@Service
public class UserService {

	private static final long USER_CREATION_LOCK_KEY = 0x5072_6973_6d55_7372L;

	private final UserRepository userRepository;
	private final Clock clock;

	public UserService(UserRepository userRepository, Clock clock) {
		this.userRepository = userRepository;
		this.clock = clock;
	}

	public boolean hasAnyUser() {
		return userRepository.count() > 0;
	}

	public Optional<UserRow> findByEmail(String email) {
		return userRepository.findByEmail(email);
	}

	/**
	 * Marks a user's email as verified.
	 *
	 * @param id the user id
	 */
	@Transactional
	public void markEmailVerified(UUID id) {
		userRepository.findById(id).ifPresent((user) -> user.verifyEmail(clock.instant()));
	}

	/**
	 * Sets a new password for an active user. Choosing it through an emailed link proves the mailbox, so the email
	 * counts as verified too.
	 *
	 * @param id the user id
	 * @param newPasswordHash the encoded new password
	 * @return the updated user, or empty when the user does not exist or is disabled
	 */
	@Transactional
	public Optional<UserRow> changePasswordAndVerifyEmail(UUID id, String newPasswordHash) {
		Optional<UserRow> found = findActiveById(id);
		found.ifPresent((user) -> {
			Instant now = clock.instant();
			user.changePasswordHash(newPasswordHash, now);
			user.verifyEmail(now);
		});
		return found;
	}

	/**
	 * Records an accepted TOTP time step unless a step at least as new was already accepted.
	 *
	 * @param id the user id
	 * @param counter the time step of the accepted code
	 * @return {@code true} when the step was new, {@code false} when the code is a replay
	 */
	@Transactional
	public boolean advanceTotpCounter(UUID id, long counter) {
		return userRepository.advanceTotpCounter(id, counter) == 1;
	}

	/**
	 * Forgets the last accepted TOTP time step, for a new or removed secret.
	 *
	 * @param id the user id
	 */
	@Transactional
	public void resetTotpCounter(UUID id) {
		userRepository.resetTotpCounter(id);
	}

	/**
	 * Finds a user that may still sign in.
	 *
	 * @param id the user id
	 * @return the user, or empty when it does not exist or is disabled
	 */
	public Optional<UserRow> findActiveById(UUID id) {
		return userRepository.findById(id).filter((user) -> !user.isDisabled());
	}

	/**
	 * Looks up the display names of several users in one query.
	 *
	 * @param ids the user ids
	 * @return the display name by user id; ids that no longer exist are absent
	 */
	public Map<UUID, String> findDisplayNames(Collection<UUID> ids) {
		return userRepository.findAllById(ids).stream()
			.collect(Collectors.toMap(UserRow::getId, UserRow::getDisplayName));
	}

	/**
	 * Serialises user creation across application instances until the current transaction ends, so a check such
	 * as "no users exist yet" cannot race with another creator. Must be called inside a transaction.
	 */
	public void lockUserCreation() {
		userRepository.acquireAdvisoryLock(USER_CREATION_LOCK_KEY);
	}

	/**
	 * Creates a user with a verified email.
	 *
	 * @param email the address
	 * @param passwordHash the encoded password
	 * @param displayName the name shown in the UI
	 * @param role the instance-level role
	 * @return the persisted user
	 */
	public UserRow createVerified(String email, String passwordHash, String displayName, UserRole role) {
		Instant now = clock.instant();
		return userRepository.save(new UserRow(email, passwordHash, displayName, role, now, now));
	}
}
