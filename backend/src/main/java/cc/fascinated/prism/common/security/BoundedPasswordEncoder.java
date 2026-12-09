package cc.fascinated.prism.common.security;

import cc.fascinated.prism.common.exception.ApiException;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Limits how many password hashes run at once. Argon2 allocates tens of MiB per hash, so unbounded concurrency (one
 * virtual thread per request) lets a flood of unauthenticated attempts exhaust the heap. A caller waits a short time
 * for a free slot and is then turned away with {@code 503 server_busy}.
 */
public class BoundedPasswordEncoder implements PasswordEncoder {

	private final PasswordEncoder delegate;
	private final Semaphore permits;
	private final Duration acquireTimeout;

	/**
	 * @param delegate the encoder that does the hashing
	 * @param maxConcurrent how many hashes may run at the same time
	 * @param acquireTimeout how long a caller waits for a free slot before being refused
	 */
	public BoundedPasswordEncoder(PasswordEncoder delegate, int maxConcurrent, Duration acquireTimeout) {
		this.delegate = delegate;
		this.permits = new Semaphore(maxConcurrent);
		this.acquireTimeout = acquireTimeout;
	}

	@Override
	public String encode(CharSequence rawPassword) {
		acquire();
		try {
			return delegate.encode(rawPassword);
		} finally {
			permits.release();
		}
	}

	@Override
	public boolean matches(CharSequence rawPassword, String encodedPassword) {
		acquire();
		try {
			return delegate.matches(rawPassword, encodedPassword);
		} finally {
			permits.release();
		}
	}

	@Override
	public boolean upgradeEncoding(String encodedPassword) {
		return delegate.upgradeEncoding(encodedPassword);
	}

	private void acquire() {
		boolean acquired;
		try {
			acquired = permits.tryAcquire(acquireTimeout.toMillis(), TimeUnit.MILLISECONDS);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			acquired = false;
		}
		if (!acquired) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "server_busy",
				"The server is busy. Try again in a moment.", Duration.ofSeconds(1));
		}
	}
}
