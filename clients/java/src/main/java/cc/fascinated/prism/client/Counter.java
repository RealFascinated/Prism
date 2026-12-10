package cc.fascinated.prism.client;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Adds up increases; the increase since the last flush is sent. Safe to use from any thread.
 * Get one from {@link PrismClient#counter(String, java.util.Map)}.
 */
public final class Counter {

	private final String name;
	private final MetricRegistry.Warnings warnings;
	private final AtomicLong totalBits = new AtomicLong(Double.doubleToRawLongBits(0.0));

	Counter(String name, MetricRegistry.Warnings warnings) {
		this.name = name;
		this.warnings = warnings;
	}

	/** Adds 1. */
	public void add() {
		add(1);
	}

	/**
	 * Adds an amount. A negative or non-finite amount is ignored with a warning to the error listener.
	 *
	 * @param amount the increase, zero or more
	 */
	public void add(double amount) {
		if (!Double.isFinite(amount) || amount < 0) {
			warnings.warn(PrismError.Reason.INVALID_METRIC, "counter '" + name + "' ignores a negative or non-finite amount", name);
			return;
		}
		totalBits.updateAndGet((bits) -> Double.doubleToRawLongBits(Double.longBitsToDouble(bits) + amount));
	}

	double take() {
		return Double.longBitsToDouble(totalBits.getAndSet(Double.doubleToRawLongBits(0.0)));
	}
}
