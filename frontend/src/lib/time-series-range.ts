/** Where a time series is drawn; all values are epoch seconds. */
export type ChartRange = {
	min: number | undefined
	max: number | undefined
	/** Drawn x of each bucket, lined up with the bucket starts. */
	positions: number[]
}

/**
 * Fits a time series to the requested range. The API aligns buckets outward, so with coarse buckets
 * (a 1d bucket on a 30 minute range) the first bucket starts long before the range and the data
 * extent says nothing about what was asked. When the range holds fewer than two buckets the axis is
 * the requested range and each bucket is drawn at the middle of its visible part, so it stays inside
 * the axis; otherwise the axis spans the first to the last bucket start.
 *
 * @param timestamps bucket starts
 * @param stepSeconds bucket width
 * @param from requested start
 * @param to requested end
 */
export function chartRange(
	timestamps: number[],
	stepSeconds: number,
	from: number,
	to: number
): ChartRange {
	if (timestamps.length === 0) {
		return { min: undefined, max: undefined, positions: [] }
	}
	if (to - from >= 2 * stepSeconds) {
		return {
			min: timestamps[0],
			max: timestamps[timestamps.length - 1],
			positions: timestamps,
		}
	}
	return {
		min: from,
		max: to,
		positions: timestamps.map((start) => {
			const visibleStart = Math.max(start, from)
			const visibleEnd = Math.min(start + stepSeconds, to)
			return (visibleStart + visibleEnd) / 2
		}),
	}
}

/**
 * Width of one bucket.
 *
 * @param timestamps bucket starts
 * @param windowFrom start of the aligned window the API queried
 * @param windowTo end of the aligned window the API queried
 */
export function bucketSeconds(
	timestamps: number[],
	windowFrom: number,
	windowTo: number
): number {
	if (timestamps.length >= 2) {
		return timestamps[1] - timestamps[0]
	}
	return windowTo - windowFrom
}
