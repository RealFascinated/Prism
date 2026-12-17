package cc.fascinated.prism.client.delivery;

import cc.fascinated.prism.client.PrismError;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

	@Test
	void startsConnectingWithNoDeadline() {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		assertEquals(ConnectionState.CONNECTING, monitor.health().state());
		assertNull(monitor.health().lastSuccessAt());
		assertNull(monitor.health().nextAttemptAt());
	}

	@Test
	void configurationFaultsWaitOneMinuteThenDoubleToFiveMinutes() {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		assertEquals(Duration.ofSeconds(60), waitAfter(monitor, ConnectionState.UNAUTHORIZED));
		assertEquals(Duration.ofSeconds(120), waitAfter(monitor, ConnectionState.UNAUTHORIZED));
		assertEquals(Duration.ofSeconds(240), waitAfter(monitor, ConnectionState.UNAUTHORIZED));
		assertEquals(Duration.ofSeconds(300), waitAfter(monitor, ConnectionState.UNAUTHORIZED));
		assertEquals(Duration.ofSeconds(300), waitAfter(monitor, ConnectionState.UNAUTHORIZED));
	}

	@Test
	void transientFaultsWaitThirtySecondsThenDoubleToFiveMinutes() {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		assertEquals(Duration.ofSeconds(30), waitAfter(monitor, ConnectionState.UNREACHABLE));
		assertEquals(Duration.ofSeconds(60), waitAfter(monitor, ConnectionState.TEMPORARILY_UNAVAILABLE));
		assertEquals(Duration.ofSeconds(120), waitAfter(monitor, ConnectionState.UNREACHABLE));
		assertEquals(Duration.ofSeconds(240), waitAfter(monitor, ConnectionState.UNREACHABLE));
		assertEquals(Duration.ofSeconds(300), waitAfter(monitor, ConnectionState.UNREACHABLE));
		assertEquals(Duration.ofSeconds(300), waitAfter(monitor, ConnectionState.UNREACHABLE));
	}

	@Test
	void recoveryResetsWaitsButKeepsTheLastError() {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		waitAfter(monitor, ConnectionState.UNREACHABLE);
		waitAfter(monitor, ConnectionState.UNREACHABLE);
		monitor.recordAccepted();

		ConnectionHealth healthy = monitor.health();
		assertEquals(ConnectionState.OK, healthy.state());
		assertEquals(now.get(), healthy.lastSuccessAt());

		monitor.recordFault(ConnectionState.UNREACHABLE, error("again"));
		assertEquals(Duration.ofSeconds(30), Duration.between(now.get(), monitor.nextAttemptAt()));
	}

	@Test
	void recoveryKeepsTheLastErrorFromBeforeTheFault() {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		monitor.recordFault(ConnectionState.UNREACHABLE, error("down"));
		monitor.recordAccepted();
		assertEquals("down", monitor.health().lastError().message());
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

	@Test
	void recordFaultRejectsStatesThatAreNotFaults() {
		DeliveryMonitor monitor = monitor(new LinkedBlockingQueue<>());
		assertThrows(IllegalArgumentException.class, () -> monitor.recordFault(ConnectionState.OK, error("x")));
		assertFalse(DeliveryMonitor.isFault(ConnectionState.OK));
		assertTrue(DeliveryMonitor.isConfigurationFault(ConnectionState.INVALID_URL));
		assertFalse(DeliveryMonitor.isConfigurationFault(ConnectionState.UNREACHABLE));
	}
}
