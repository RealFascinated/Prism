package cc.fascinated.prism.client;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Adds up increases; the increase since the last flush is sent. Safe to use from any thread.
 * Get one from {@link PrismClient#counter(String, java.util.Map)}.
 */
public final class Counter {

	private final AtomicLong totalBits = new AtomicLong(Double.doubleToRawLongBits(0.0));

	public void add() {
		add(1);
	}

	/**
	 * Adds an amount.
	 *
	 * @param amount the increase, zero or more
	 * @throws IllegalArgumentException when the amount is negative or not a finite number
	 */
	public void add(double amount) {
		if (!Double.isFinite(amount)) {
			throw new IllegalArgumentException("counter amount must be a finite number");
		}
		if (amount < 0) {
			throw new IllegalArgumentException("counter amount must not be negative");
		}
		totalBits.updateAndGet((bits) -> Double.doubleToRawLongBits(Double.longBitsToDouble(bits) + amount));
	}

	double take() {
		return Double.longBitsToDouble(totalBits.getAndSet(Double.doubleToRawLongBits(0.0)));
	}
}
