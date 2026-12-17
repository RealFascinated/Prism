package cc.fascinated.prism.client;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Holds the last value that was set; it is sent every window once it has been set. Safe to use
 * from any thread. Get one from {@link PrismClient#gauge(String, java.util.Map)}.
 */
public final class Gauge {

	private static final long UNSET = Double.doubleToRawLongBits(Double.NaN);

	private final AtomicLong valueBits = new AtomicLong(UNSET);

	/**
	 * Sets the value.
	 *
	 * @param value the current value
	 * @throws IllegalArgumentException when the value is not a finite number
	 */
	public void set(double value) {
		if (!Double.isFinite(value)) {
			throw new IllegalArgumentException("gauge value must be a finite number");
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
