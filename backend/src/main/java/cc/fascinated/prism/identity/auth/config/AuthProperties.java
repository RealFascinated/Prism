package cc.fascinated.prism.identity.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Authentication settings, bound from {@code prism.auth}. The idle session timeout is Spring's
 * {@code spring.session.timeout}.
 *
 * @param cookieSecure whether the session and CSRF cookies carry {@code Secure}; on in production, off for local HTTP
 * @param absoluteSessionTimeout maximum session age regardless of activity
 * @param sessionTouchInterval how old a session's stored last activity must be before a request refreshes it; the
 * idle timeout is accurate to this interval
 * @param lockout failed-login limiting
 * @param password Argon2id parameters and hashing concurrency
 * @param throttle limits on emailed flows and failed-login audit rows
 */
@ConfigurationProperties("prism.auth")
public record AuthProperties(
	boolean cookieSecure,
	@DefaultValue("90d") Duration absoluteSessionTimeout,
	@DefaultValue("1m") Duration sessionTouchInterval,
	@DefaultValue Lockout lockout,
	@DefaultValue Password password,
	@DefaultValue Throttle throttle) {

	/**
	 * Failed-login limiting per email and client IP.
	 *
	 * @param maxAttempts failed logins per email and IP that trigger a lock
	 * @param accountMaxAttempts failed logins per email from any IP that trigger a lock, so rotating IPs does not
	 * give unlimited guesses
	 * @param window how long failures are counted from the first one
	 * @param duration how long a lock lasts
	 */
	public record Lockout(@DefaultValue("5") int maxAttempts, @DefaultValue("20") int accountMaxAttempts,
		@DefaultValue("15m") Duration window, @DefaultValue("15m") Duration duration) {
	}

	/**
	 * Argon2id cost parameters for password hashing.
	 *
	 * @param memoryKib Argon2 memory cost in KiB
	 * @param iterations Argon2 time cost
	 * @param parallelism Argon2 lanes
	 * @param maxConcurrentHashes hashes that may run at once; more callers wait, then get 503
	 * @param acquireTimeout how long a caller waits for a free hashing slot
	 */
	public record Password(@DefaultValue("19456") int memoryKib, @DefaultValue("2") int iterations,
		@DefaultValue("1") int parallelism, @DefaultValue("4") int maxConcurrentHashes,
		@DefaultValue("2s") Duration acquireTimeout) {
	}

	/**
	 * Limits on forgot-password, resend-verification and failed-login audit rows.
	 *
	 * @param emailRequests requests per email address in the window
	 * @param ipRequests requests per client IP in the window
	 * @param window how long those requests are counted
	 * @param failedLoginAudits failed-login audit rows written per email and per IP in the lockout window; further
	 * failures are still counted and locked but not recorded
	 */
	public record Throttle(@DefaultValue("3") int emailRequests, @DefaultValue("20") int ipRequests,
		@DefaultValue("1h") Duration window, @DefaultValue("20") int failedLoginAudits) {
	}
}
