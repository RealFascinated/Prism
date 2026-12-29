package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceWindow;
import java.util.ArrayList;
import java.util.List;

/**
 * How many actors were connected at one place over time, as pieces that do not overlap. Between two pieces nobody was.
 */
final class PresenceTimeline {

	/**
	 * A piece of the timeline. It keeps only the level it begins with and the first moment of the highest level it reaches,
	 * which is all a bucket made of whole pieces needs.
	 */
	private record Piece(long from, long until, long level, long peak, long peakAt) {
	}

	/**
	 * What the timeline tells of each bucket.
	 *
	 * @param levels  how many actors were connected at its start
	 * @param peaks   the most that were connected at once inside it
	 * @param peakAts when that was first the case, meaningless when the peak is 0
	 */
	record Buckets(long[] levels, long[] peaks, long[] peakAts) {
	}

	/**
	 * What the timeline tells of the whole range.
	 *
	 * @param peak    the most actors connected at once
	 * @param peakAt  when that was first the case, meaningless when the peak is 0
	 * @param current how many were connected at the last known instant
	 */
	record Summary(long peak, long peakAt, long current) {
	}

	private final PresenceWindow window;
	private final List<Piece> pieces = new ArrayList<>();

	PresenceTimeline(PresenceWindow window) {
		this.window = window;
	}

	/**
	 * Adds a piece. What lies after the horizon is cut off, and a piece nobody was connected in is left out.
	 *
	 * @param from   the start of the piece
	 * @param until  its exclusive end
	 * @param level  how many were connected at its start
	 * @param peak   the most that were connected at once in it
	 * @param peakAt when that was first the case
	 */
	void add(long from, long until, long level, long peak, long peakAt) {
		long known = Math.min(until, window.horizon());
		if (from < known && peak > 0) {
			pieces.add(new Piece(from, known, level, peak, peakAt));
		}
	}

	/**
	 * @return the most actors that were connected at once in any piece
	 */
	long highest() {
		return pieces.stream().mapToLong(Piece::peak).max().orElse(0);
	}

	Buckets buckets() {
		int count = window.bucketCount();
		Buckets buckets = new Buckets(new long[count], new long[count], new long[count]);
		for (Piece piece : pieces) {
			int first = (int) Math.max(0, Math.floorDiv(piece.from() - window.bucketFrom(), window.bucketWidth()));
			long end = Math.min(count, Math.ceilDiv(piece.until() - window.bucketFrom(), window.bucketWidth()));
			for (int bucket = first; bucket < end; bucket++) {
				long bucketStart = window.bucketFrom() + bucket * window.bucketWidth();
				if (piece.from() <= bucketStart) {
					buckets.levels()[bucket] = piece.level();
				}
				long peakAt = Math.max(piece.peakAt(), bucketStart);
				if (piece.peak() > buckets.peaks()[bucket]
					|| piece.peak() == buckets.peaks()[bucket] && peakAt < buckets.peakAts()[bucket]) {
					buckets.peaks()[bucket] = piece.peak();
					buckets.peakAts()[bucket] = peakAt;
				}
			}
		}
		return buckets;
	}

	Summary summary() {
		long peak = 0;
		long peakAt = 0;
		long current = 0;
		for (Piece piece : pieces) {
			if (piece.until() == window.horizon()) {
				current = piece.level();
			}
			if (piece.from() >= window.to() || piece.until() <= window.from()) {
				continue;
			}
			long at = Math.max(piece.peakAt(), window.from());
			if (piece.peak() > peak || piece.peak() == peak && at < peakAt) {
				peak = piece.peak();
				peakAt = at;
			}
		}
		return new Summary(peak, peakAt, current);
	}
}
