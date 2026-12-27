package cc.fascinated.prism.identity.auth.service.throttle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

class AttemptThrottleTests extends IntegrationTestBase {

	@Autowired
	private StringRedisTemplate redis;
	@Autowired
	private AttemptThrottle throttle;

	@BeforeEach
	void resetState() {
		redis.getConnectionFactory().getConnection().serverCommands().flushAll();
	}

	@Test
	void refusesOnceOverTheLimit() {
		Duration window = Duration.ofMinutes(1);
		throttle.assertAllowed("test", "a@example.com", 2, window);
		throttle.assertAllowed("test", "A@example.com ", 2, window);
		assertThatThrownBy(() -> throttle.assertAllowed("test", "a@example.com", 2, window))
			.isInstanceOfSatisfying(ApiException.class, (exception) -> {
				assertThat(exception.getCode()).isEqualTo("too_many_requests");
				assertThat(exception.getRetryAfter()).isPositive();
			});
		throttle.assertAllowed("test", "b@example.com", 2, window);
	}
}
