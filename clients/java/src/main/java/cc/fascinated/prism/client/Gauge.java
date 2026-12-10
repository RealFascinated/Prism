package cc.fascinated.prism.client;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Holds the last value that was set; it is sent every window once it has been set. Safe to use
 * from any thread. Get one from {@link PrismClient#gauge(String, java.util.Map)}.
 */
public final class Gauge {

	private static final long UNSET = Double.doubleToRawLongBits(Double.NaN);

	private final String name;
	private final MetricRegistry.Warnings warnings;
	private final AtomicLong valueBits = new AtomicLong(UNSET);

	Gauge(String name, MetricRegistry.Warnings warnings) {
		this.name = name;
		this.warnings = warnings;
	}

	/**
	 * Sets the value. A non-finite value is ignored with a warning to the error listener.
	 *
	 * @param value the current value
	 */
	public void set(double value) {
		if (!Double.isFinite(value)) {
			warnings.warn(PrismError.Reason.INVALID_METRIC, "gauge '" + name + "' ignores a non-finite value", name);
			return;
		}
		valueBits.set(Double.doubleToRawLongBits(value));
	}

	/**
	 * @return the last value, or null when it was never set
	 */
	Double current() {
		long bits = valueBits.get();
		return bits == UNSET ? null : Double.longBitsToDouble(bits);
	}
}
