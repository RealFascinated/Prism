package cc.fascinated.prism.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

class BoundedPasswordEncoderTests {

	private static final class BlockingEncoder implements PasswordEncoder {

		final CountDownLatch entered = new CountDownLatch(1);
		final CountDownLatch release = new CountDownLatch(1);

		@Override
		public String encode(CharSequence rawPassword) {
			return "hash";
		}

		@Override
		public boolean matches(CharSequence rawPassword, String encodedPassword) {
			entered.countDown();
			try {
				release.await(10, TimeUnit.SECONDS);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
			return true;
		}
	}

	@Test
	void refusesWithServiceUnavailableWhenAllSlotsAreBusy() throws Exception {
		BlockingEncoder delegate = new BlockingEncoder();
		BoundedPasswordEncoder encoder = new BoundedPasswordEncoder(delegate, 1, Duration.ofMillis(100));
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			Future<Boolean> running = executor.submit(() -> encoder.matches("a", "b"));
			assertThat(delegate.entered.await(5, TimeUnit.SECONDS)).isTrue();

			assertThatThrownBy(() -> encoder.matches("a", "b")).isInstanceOfSatisfying(ApiException.class,
				(exception) -> {
					assertThat(exception.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
					assertThat(exception.getCode()).isEqualTo("server_busy");
				});

			delegate.release.countDown();
			assertThat(running.get(5, TimeUnit.SECONDS)).isTrue();
			assertThat(encoder.encode("a")).isEqualTo("hash");
		} finally {
			executor.shutdownNow();
		}
	}
}
