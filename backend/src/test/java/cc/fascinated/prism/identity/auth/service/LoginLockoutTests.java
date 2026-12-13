package cc.fascinated.prism.identity.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.identity.auth.config.AuthProperties;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

class LoginLockoutTests extends IntegrationTestBase {

	private static final String EMAIL = "lockout@example.com";
	private static final String IP = "203.0.113.7";
	private static final int MAX_ATTEMPTS = 5;
	private static final int ACCOUNT_MAX_ATTEMPTS = 8;
	private static final Duration LOCK_DURATION = Duration.ofSeconds(2);

	@Autowired
	private StringRedisTemplate redis;
	@Autowired
	private AuthProperties authProperties;

	private LoginLockout lockout;

	@BeforeEach
	void resetState() {
		redis.getConnectionFactory().getConnection().serverCommands().flushAll();
		AuthProperties.Lockout settings =
			new AuthProperties.Lockout(MAX_ATTEMPTS, ACCOUNT_MAX_ATTEMPTS, Duration.ofMinutes(15), LOCK_DURATION);
		lockout = new LoginLockout(redis, new AuthProperties(false, authProperties.absoluteSessionTimeout(),
			authProperties.sessionTouchInterval(),
			settings, authProperties.password(), authProperties.throttle()));
	}

	private Set<String> keys(String kind) {
		return redis.keys("prism:auth:login:" + kind + ":*");
	}

	@Test
	void incrementsCounterAndSetsTtlOnFirstFailure() {
		lockout.recordFailure(EMAIL, IP);
		String key = keys("fail").stream().filter((candidate) -> !candidate.endsWith(":any")).findFirst().orElseThrow();
		assertThat(redis.opsForValue().get(key)).isEqualTo("1");
		Long ttl = redis.getExpire(key, java.util.concurrent.TimeUnit.SECONDS);
		assertThat(ttl).isBetween(1L, 900L);

		lockout.recordFailure(EMAIL, IP);
		assertThat(redis.opsForValue().get(key)).isEqualTo("2");
		assertThat(redis.getExpire(key, java.util.concurrent.TimeUnit.SECONDS)).isPositive();
		assertThat(keys("lock")).isEmpty();
	}

	@Test
	void rotatingIpsStillLocksTheAccount() {
		for (int i = 0; i < ACCOUNT_MAX_ATTEMPTS; i++) {
			lockout.recordFailure(EMAIL, "198.51.100." + i);
		}
		assertThatThrownBy(() -> lockout.assertNotLocked(EMAIL, "203.0.113.200")).isInstanceOf(ApiException.class);
		lockout.assertNotLocked("other@example.com", "203.0.113.200");
	}

	@Test
	void clearLiftsTheAccountLock() {
		for (int i = 0; i < ACCOUNT_MAX_ATTEMPTS; i++) {
			lockout.recordFailure(EMAIL, "198.51.100." + i);
		}
		lockout.clear(EMAIL);
		lockout.assertNotLocked(EMAIL, "203.0.113.200");
	}

	@Test
	void locksAndDeletesCounterAtThreshold() {
		for (int i = 0; i < MAX_ATTEMPTS; i++) {
			lockout.assertNotLocked(EMAIL, IP);
			lockout.recordFailure(EMAIL, IP);
		}
		assertThat(keys("fail").stream().filter((key) -> !key.endsWith(":any"))).isEmpty();
		assertThat(keys("lock").stream().filter((key) -> !key.endsWith(":any"))).hasSize(1);
		assertThatThrownBy(() -> lockout.assertNotLocked(EMAIL, IP)).isInstanceOf(ApiException.class);
	}

	@Test
	void lockExpires() {
		for (int i = 0; i < MAX_ATTEMPTS; i++) {
			lockout.recordFailure(EMAIL, IP);
		}
		assertThatThrownBy(() -> lockout.assertNotLocked(EMAIL, IP)).isInstanceOf(ApiException.class);
		Await.untilAsserted(() -> assertThatCode(() -> lockout.assertNotLocked(EMAIL, IP)).doesNotThrowAnyException());
		assertThat(keys("lock")).isEmpty();
	}

	@Test
	void concurrentFailuresLockOnceAndLeaveNoCounterWithoutTtl() throws Exception {
		int threads = 20;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> futures = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			futures.add(executor.submit(() -> {
				start.await();
				lockout.recordFailure(EMAIL, IP);
				return null;
			}));
		}
		start.countDown();
		for (Future<?> future : futures) {
			future.get();
		}
		executor.shutdown();

		assertThat(keys("lock").stream().filter((key) -> !key.endsWith(":any"))).hasSize(1);
		// 20 failures with a threshold of 5: the counter restarts after each lock, so at most 4 remain
		for (String key : keys("fail").stream().filter((candidate) -> !candidate.endsWith(":any")).toList()) {
			assertThat(Long.parseLong(redis.opsForValue().get(key))).isLessThan(MAX_ATTEMPTS);
			assertThat(redis.getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS)).isPositive();
		}
	}
}
