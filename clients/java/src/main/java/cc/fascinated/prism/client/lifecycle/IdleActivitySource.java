package cc.fascinated.prism.client.lifecycle;

import cc.fascinated.prism.client.Actor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * An {@link ActivitySource} for adapters that only see input events. Each {@link #markActive} counts the actor as
 * active for the idle threshold after it, so an actor who stays quiet for longer than the threshold stops counting
 * at the end of that threshold. Overlapping marks are counted once.
 */
public final class IdleActivitySource implements ActivitySource {

	private static final long NANOS_PER_MILLI = 1_000_000L;
	private static final long MAX_WINDOW_NANOS = ActivityWindow.MAX_WINDOW_MILLIS * NANOS_PER_MILLI;

	private final long idleNanos;
	private final LongSupplier nanoClock;
	private final ConcurrentHashMap<Actor, State> states = new ConcurrentHashMap<>();

	/** One actor's measurement; every method that touches it holds its monitor. */
	private static final class State {

		private long windowStartNanos;
		/** Disjoint, ascending spans {start, end} in nanoseconds during which the actor counted as active. */
		private final List<long[]> spans = new ArrayList<>();

		private State(long windowStartNanos) {
			this.windowStartNanos = windowStartNanos;
		}
	}

	/**
	 * Uses the JVM's monotonic clock.
	 *
	 * @param idleThreshold how long an actor stays active after a mark, at least 1 millisecond
	 * @throws IllegalArgumentException when the threshold is shorter than 1 millisecond
	 */
	public IdleActivitySource(Duration idleThreshold) {
		this(idleThreshold, System::nanoTime);
	}

	/**
	 * Uses the given monotonic clock, for adapters that have their own time source and for tests.
	 *
	 * @param idleThreshold how long an actor stays active after a mark, at least 1 millisecond
	 * @param nanoClock the monotonic clock in nanoseconds
	 * @throws IllegalArgumentException when the threshold is shorter than 1 millisecond
	 */
	public IdleActivitySource(Duration idleThreshold, LongSupplier nanoClock) {
		Objects.requireNonNull(idleThreshold, "idleThreshold");
		if (idleThreshold.toMillis() < 1) {
			throw new IllegalArgumentException("idleThreshold must be at least 1 millisecond");
		}
		this.idleNanos = idleThreshold.toNanos();
		this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
	}

	/**
	 * Records that the actor did something now.
	 *
	 * @param actor the actor that was active
	 */
	public void markActive(Actor actor) {
		long now = nanoClock.getAsLong();
		State state = states.computeIfAbsent(actor, (key) -> new State(now));
		synchronized (state) {
			long activeUntil = now + idleNanos;
			if (!state.spans.isEmpty()) {
				long[] last = state.spans.get(state.spans.size() - 1);
				if (now <= last[1]) {
					last[1] = Math.max(last[1], activeUntil);
					return;
				}
			}
			state.spans.add(new long[] {now, activeUntil});
		}
	}

	/**
	 * Starts the actor's measurement at the join. A mark taken before the join may have created the state already; its
	 * window and spans from before the join are dropped so only time after the join is counted.
	 *
	 * @param actor the joined actor
	 * @param nowNanos the monotonic clock at the join
	 */
	@Override
	public void begin(Actor actor, long nowNanos) {
		State state = states.computeIfAbsent(actor, (key) -> new State(nowNanos));
		synchronized (state) {
			state.windowStartNanos = nowNanos;
			trimBefore(state.spans, nowNanos);
		}
	}

	/**
	 * Splits the time since the previous drain into spans of at most 300000 ms and counts the active part of each.
	 *
	 * @param actor the actor
	 * @param nowNanos the monotonic clock now; earlier values give no windows
	 * @return the windows, oldest first, possibly empty
	 */
	@Override
	public List<ActivityWindow> drain(Actor actor, long nowNanos) {
		State state = states.get(actor);
		if (state == null) {
			return List.of();
		}
		synchronized (state) {
			List<ActivityWindow> windows = new ArrayList<>();
			if (nowNanos > state.windowStartNanos) {
				for (long chunkStart = state.windowStartNanos; chunkStart < nowNanos; chunkStart += MAX_WINDOW_NANOS) {
					long chunkEnd = Math.min(nowNanos, chunkStart + MAX_WINDOW_NANOS);
					long activeNanos = activeWithin(state.spans, chunkStart, chunkEnd);
					long windowMillis = (chunkEnd - chunkStart) / NANOS_PER_MILLI;
					if (windowMillis > 0) {
						windows.add(new ActivityWindow(windowMillis, activeNanos / NANOS_PER_MILLI));
					}
				}
				state.windowStartNanos = nowNanos;
				trimBefore(state.spans, nowNanos);
			}
			return windows;
		}
	}

	@Override
	public void release(Actor actor) {
		states.remove(actor);
	}

	/**
	 * Adds up the part of the spans that lies inside a range.
	 *
	 * @param spans the active spans
	 * @param rangeStart start of the range in nanoseconds
	 * @param rangeEnd end of the range in nanoseconds
	 * @return the active nanoseconds inside the range
	 */
	private static long activeWithin(List<long[]> spans, long rangeStart, long rangeEnd) {
		long total = 0;
		for (long[] span : spans) {
			long overlapStart = Math.max(span[0], rangeStart);
			long overlapEnd = Math.min(span[1], rangeEnd);
			if (overlapEnd > overlapStart) {
				total += overlapEnd - overlapStart;
			}
		}
		return total;
	}

	/**
	 * Drops the time before a drain point, keeping the part of a span that runs on past it.
	 *
	 * @param spans the active spans, changed in place
	 * @param drainNanos the drain point
	 */
	private static void trimBefore(List<long[]> spans, long drainNanos) {
		spans.removeIf((span) -> span[1] <= drainNanos);
		for (long[] span : spans) {
			span[0] = Math.max(span[0], drainNanos);
		}
	}
}
