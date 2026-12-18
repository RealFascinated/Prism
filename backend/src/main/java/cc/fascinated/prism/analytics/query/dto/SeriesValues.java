package cc.fascinated.prism.analytics.query.dto;

import java.util.AbstractList;
import java.util.RandomAccess;

/**
 * The values of one series as a window over a primitive array, where NaN is a gap. It is a list of doubles that boxes a
 * value only when someone asks for it as an object, and {@link SeriesValuesSerializer} writes it without boxing, so a
 * series of a thousand buckets costs one array and no per-bucket objects. The current and the previous period of a
 * query share one array.
 */
public final class SeriesValues extends AbstractList<Double> implements RandomAccess {

	private final double[] values;
	private final int from;
	private final int size;
	private final int firstPresent;

	private SeriesValues(double[] values, int from, int size, int firstPresent) {
		this.values = values;
		this.from = from;
		this.size = size;
		this.firstPresent = firstPresent;
	}

	/**
	 * Views {@code values[from, to)} as a series.
	 *
	 * @param values       one value per bucket, NaN where there is none
	 * @param from         the first bucket of the series
	 * @param to           the end of the series, exclusive
	 * @param firstPresent the first bucket that holds data; the buckets before it read as gaps whatever the array holds
	 * @return the series
	 */
	public static SeriesValues of(double[] values, int from, int to, int firstPresent) {
		return new SeriesValues(values, from, to - from, firstPresent);
	}

	/**
	 * @param index the position in the series
	 * @return the value, or NaN for a gap
	 */
	public double doubleAt(int index) {
		return from + index < firstPresent ? Double.NaN : values[from + index];
	}

	@Override
	public Double get(int index) {
		if (index < 0 || index >= size) {
			throw new IndexOutOfBoundsException(index);
		}
		double value = doubleAt(index);
		return Double.isNaN(value) ? null : value;
	}

	@Override
	public int size() {
		return size;
	}
}
