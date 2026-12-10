/** A populated bucket of a series; `isolated` means both neighbouring buckets are empty. */
export type SeriesPoint = {
	value: [number, number]
	isolated: boolean
}

/**
 * Keeps only the populated buckets of a series so the chart's axis tooltip
 * snaps to the nearest real point instead of an empty bucket that would show nothing.
 *
 * @param timestamps bucket starts in epoch seconds
 * @param values values lined up with `timestamps`; missing entries count as empty
 * @return points with x in epoch milliseconds
 */
export function populatedPoints(
	timestamps: number[],
	values: (number | null)[]
): SeriesPoint[] {
	const points: SeriesPoint[] = []
	timestamps.forEach((timestamp, position) => {
		const current = values[position]
		if (current == null) {
			return
		}
		points.push({
			value: [timestamp * 1000, current],
			isolated: values[position - 1] == null && values[position + 1] == null,
		})
	})
	return points
}
