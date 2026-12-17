package cc.fascinated.prism.client.delivery;

import cc.fascinated.prism.client.PrismError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class DeliveryMonitorTest {

	private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

	private final AtomicReference<Instant> now = new AtomicReference<>(START);
	private final Clock clock = new Clock() {
		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now.get();
		}
	};

	private static DeliveryError error(String message) {
		return new DeliveryError(PrismError.Reason.BATCH_REJECTED, 401, message, START);
	}

	private DeliveryMonitor monitor(BlockingQueue<ConnectionHealth> changes) {
		return new DeliveryMonitor(clock, changes::add);
	}

	private ConnectionHealth nextChange(BlockingQueue<ConnectionHealth> changes) throws InterruptedException {
		ConnectionHealth change = changes.poll(5, TimeUnit.SECONDS);
		assertNotNull(change, "expected a health change");
		return change;
	}

	/**
	 * Records a fault and returns how long the monitor now waits, measured from the current clock.
	 */
	private Duration waitAfter(DeliveryMonitor monitor, ConnectionState state) {
		monitor.recordFault(state, error("fault"));
		return Duration.between(now.get(), monitor.nextAttemptAt());
	}

	/**
	 * Each repeated fault doubles the wait from the state's base, capped at five minutes.
	 */
	@ParameterizedTest
	@CsvSource({"UNAUTHORIZED,60", "INVALID_URL,60", "UNREACHABLE,30", "TEMPORARILY_UNAVAILABLE,30"})
	void repeatedFaultsDoubleTheWaitUpToFiveMinutes(ConnectionState state, long baseSeconds) {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		for (int attempt = 0; attempt < 6; attempt++) {
			assertEquals(Duration.ofSeconds(Math.min(baseSeconds * (1L << attempt), 300L)), waitAfter(monitor, state));
		}
	}

	@Test
	void recoveryResetsTheWaitAndKeepsTheLastErrorFromBeforeTheFault() {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		monitor.recordFault(ConnectionState.UNREACHABLE, error("down"));
		monitor.recordFault(ConnectionState.UNREACHABLE, error("down"));
		monitor.recordAccepted();

		ConnectionHealth healthy = monitor.health();
		assertEquals(ConnectionState.OK, healthy.state());
		assertEquals(now.get(), healthy.lastSuccessAt());
		assertEquals("down", healthy.lastError().message());

		monitor.recordFault(ConnectionState.UNREACHABLE, error("again"));
		assertEquals(Duration.ofSeconds(30), Duration.between(now.get(), monitor.nextAttemptAt()));
	}

	@Test
	void listenerIsNotifiedOnlyWhenTheStateChanges() throws InterruptedException {
		BlockingQueue<ConnectionHealth> changes = new LinkedBlockingQueue<>();
		DeliveryMonitor monitor = monitor(changes);
		monitor.recordFault(ConnectionState.UNREACHABLE, error("one"));
		monitor.recordFault(ConnectionState.UNREACHABLE, error("two"));
		monitor.recordAccepted();

		assertEquals(ConnectionState.UNREACHABLE, nextChange(changes).state());
		assertEquals(ConnectionState.OK, nextChange(changes).state());
		assertNull(changes.poll(200, TimeUnit.MILLISECONDS));
	}

	@Test
	void listenerFailureDoesNotStopLaterNotifications() throws InterruptedException {
		BlockingQueue<ConnectionHealth> changes = new LinkedBlockingQueue<>();
		DeliveryMonitor monitor = new DeliveryMonitor(clock, (change) -> {
			changes.add(change);
			if (change.state() == ConnectionState.UNREACHABLE) {
				throw new IllegalStateException("listener broke");
			}
		});
		monitor.recordFault(ConnectionState.UNREACHABLE, error("down"));
		monitor.recordAccepted();

		assertEquals(ConnectionState.UNREACHABLE, nextChange(changes).state());
		assertEquals(ConnectionState.OK, nextChange(changes).state());
	}
}
