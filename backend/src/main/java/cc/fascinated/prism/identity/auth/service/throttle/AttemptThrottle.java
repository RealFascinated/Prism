package cc.fascinated.prism.identity.auth.service.throttle;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.crypto.HashUtils;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Fixed-window counters in Dragonfly for actions that must not be repeated without limit, such as emailed links and
 * failed-login audit rows. The subject is hashed so addresses never sit in Dragonfly. Every call counts, whether or
 * not the subject exists, so the outcome reveals nothing about accounts.
 */
@Service
public class AttemptThrottle {

	private static final String KEY_PREFIX = "prism:throttle:";

	/** Counts a use and sets the window on the first one in a single step, returning the new count and remaining ms. */
	@SuppressWarnings("rawtypes")
	private static final DefaultRedisScript<List> COUNT = new DefaultRedisScript<>("""
		local count = redis.call('INCR', KEYS[1])
		if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
		return {count, redis.call('PTTL', KEYS[1])}
		""", List.class);

	private final StringRedisTemplate redis;

	public AttemptThrottle(StringRedisTemplate redis) {
		this.redis = redis;
	}

	/**
	 * Counts a use and refuses it once the limit is exceeded.
	 *
	 * @param action what is being limited, for example {@code forgot-email}
	 * @param subject the email or IP the limit applies to
	 * @param limit uses allowed per window
	 * @param window how long uses are counted from the first one
	 * @throws ApiException 429 {@code too_many_requests} with {@code Retry-After} once over the limit
	 */
	public void assertAllowed(String action, String subject, int limit, Duration window) {
		List<?> result = count(action, subject, window);
		if ((Long) result.get(0) > limit) {
			long remainingMillis = Math.max((Long) result.get(1), 1000L);
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_requests",
				"Too many requests. Try again later.", Duration.ofMillis(remainingMillis));
		}
	}

	/**
	 * Counts a use and reports whether it is within the limit, without failing the caller.
	 *
	 * @param action what is being limited
	 * @param subject the value the limit applies to
	 * @param limit uses allowed per window
	 * @param window how long uses are counted from the first one
	 * @return {@code true} while within the limit
	 */
	public boolean tryAcquire(String action, String subject, int limit, Duration window) {
		return (Long) count(action, subject, window).get(0) <= limit;
	}

	private List<?> count(String action, String subject, Duration window) {
		String key = KEY_PREFIX + action + ":" + HashUtils.sha256Hex(subject.strip().toLowerCase(Locale.ROOT));
		return redis.execute(COUNT, List.of(key), Long.toString(window.toMillis()));
	}
}
