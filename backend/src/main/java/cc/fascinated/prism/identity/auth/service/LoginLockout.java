package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.identity.auth.config.AuthProperties;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Limits failed attempts in Dragonfly per email and client IP, and per email alone so changing IP does not give a
 * fresh counter. The password step and the second factor have separate counters so a correct password cannot reset
 * the count of wrong codes. Failures are counted in a window that starts at the first
 * one; reaching a limit sets a lock for a fixed duration. The key hashes the email so addresses never sit in
 * Dragonfly, and it is derived the same way whether or not the account exists, so locking reveals nothing about it.
 */
@Service
public class LoginLockout {

	/**
	 * What is being guarded, each with its own counter and lock.
	 */
	public enum Scope {
		PASSWORD("login"),
		SECOND_FACTOR("2fa");

		private final String keySegment;

		Scope(String keySegment) {
			this.keySegment = keySegment;
		}
	}

	private static final String KEY_PREFIX = "prism:auth:";

	/** Counts a failure and sets the lock in one atomic step, so a crash cannot leave a counter without a TTL. */
	private static final DefaultRedisScript<Long> RECORD_FAILURE = new DefaultRedisScript<>("""
		local count = redis.call('INCR', KEYS[1])
		if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
		if count >= tonumber(ARGV[2]) then
			redis.call('SET', KEYS[2], '1', 'PX', ARGV[3])
			redis.call('DEL', KEYS[1])
		end
		return count
		""", Long.class);

	private final StringRedisTemplate redis;
	private final AuthProperties.Lockout settings;

	public LoginLockout(StringRedisTemplate redis, AuthProperties properties) {
		this.redis = redis;
		this.settings = properties.lockout();
	}

	/**
	 * Refuses the attempt while the email and IP are locked.
	 *
	 * @param email the email being tried
	 * @param ip the client address
	 * @throws ApiException 429 {@code account_locked} with {@code Retry-After} while locked
	 */
	public void assertNotLocked(String email, String ip) {
		assertNotLocked(Scope.PASSWORD, email, ip);
	}

	/**
	 * Refuses the attempt while the email and IP are locked for the scope.
	 *
	 * @param scope what is being guarded
	 * @param email the email being tried
	 * @param ip the client address
	 * @throws ApiException 429 {@code account_locked} with {@code Retry-After} while locked
	 */
	public void assertNotLocked(Scope scope, String email, String ip) {
		long remainingMillis = Math.max(remaining(lockKey(scope, identity(email, ip))),
			remaining(lockKey(scope, accountIdentity(email))));
		if (remainingMillis > 0) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "account_locked",
				"Too many failed login attempts. Try again later.", Duration.ofMillis(remainingMillis));
		}
	}

	private long remaining(String lockKey) {
		Long remainingMillis = redis.getExpire(lockKey, TimeUnit.MILLISECONDS);
		return remainingMillis == null ? 0 : remainingMillis;
	}

	/**
	 * Counts a failed attempt, locking the email and IP once the limit is reached.
	 *
	 * @param email the email that was tried
	 * @param ip the client address
	 */
	public void recordFailure(String email, String ip) {
		recordFailure(Scope.PASSWORD, email, ip);
	}

	/**
	 * Counts a failed attempt for the scope, locking the email and IP once the limit is reached.
	 *
	 * @param scope what is being guarded
	 * @param email the email that was tried
	 * @param ip the client address
	 */
	public void recordFailure(Scope scope, String email, String ip) {
		count(scope, identity(email, ip), settings.maxAttempts());
		count(scope, accountIdentity(email), settings.accountMaxAttempts());
	}

	private void count(Scope scope, String identity, int maxAttempts) {
		redis.execute(RECORD_FAILURE, List.of(failureKey(scope, identity), lockKey(scope, identity)),
			Long.toString(settings.window().toMillis()), Integer.toString(maxAttempts),
			Long.toString(settings.duration().toMillis()));
	}

	/**
	 * Forgets earlier failures of the email, from this IP and overall, after a successful login.
	 *
	 * @param email the email that logged in
	 * @param ip the client address
	 */
	public void reset(String email, String ip) {
		reset(Scope.PASSWORD, email, ip);
	}

	/**
	 * Forgets earlier failures of a scope after a success.
	 *
	 * @param scope what was guarded
	 * @param email the email that succeeded
	 * @param ip the client address
	 */
	public void reset(Scope scope, String email, String ip) {
		redis.delete(List.of(failureKey(scope, identity(email, ip)), failureKey(scope, accountIdentity(email))));
	}

	/**
	 * Lifts the locks and forgets the failures of an email in every scope and from every client address, because a
	 * completed password reset or an administrator's 2FA reset proves the owner is back.
	 *
	 * @param email the email whose lockout is cleared
	 */
	public void clear(String email) {
		ScanOptions options = ScanOptions.scanOptions().match(KEY_PREFIX + "*:*:" + emailHash(email) + ":*").count(100).build();
		try (Cursor<String> keys = redis.scan(options)) {
			keys.forEachRemaining(redis::delete);
		}
	}

	private static String failureKey(Scope scope, String identity) {
		return KEY_PREFIX + scope.keySegment + ":fail:" + identity;
	}

	private static String lockKey(Scope scope, String identity) {
		return KEY_PREFIX + scope.keySegment + ":lock:" + identity;
	}

	private static String accountIdentity(String email) {
		return emailHash(email) + ":any";
	}

	private static String identity(String email, String ip) {
		return emailHash(email) + ":" + HashUtils.sha256Hex(ip);
	}

	private static String emailHash(String email) {
		return HashUtils.sha256Hex(email.strip().toLowerCase(Locale.ROOT));
	}
}
