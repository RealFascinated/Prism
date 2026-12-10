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

const maxSnapPixels = 28
const minSnapPixels = 8

/**
 * Whether the pointer is close enough to a point for its tooltip to show. The reach is half a bucket
 * so hovering between close points still picks the nearest one, but sparse data never grabs a
 * pointer that is far away; it is capped so wide buckets don't snap from across the chart.
 *
 * @param distancePixels horizontal distance between the pointer and the point
 * @param bucketPixels drawn width of one bucket
 */
export function isWithinSnapReach(
	distancePixels: number,
	bucketPixels: number
): boolean {
	const reach = Math.min(
		maxSnapPixels,
		Math.max(minSnapPixels, bucketPixels / 2)
	)
	return distancePixels <= reach
}

/** A series' value at the hovered bucket, with its vertical extent on screen in pixels. */
export type HoverCandidate = {
	seriesIndex: number
	top: number
	bottom: number
}

/**
 * Picks the series the pointer is on at the hovered bucket, like a single-series tooltip: the one
 * whose line, point or bar segment is vertically nearest the pointer. A segment containing the
 * pointer wins outright.
 *
 * @param candidates one entry per series that has a value at the bucket; a line point has equal `top` and `bottom`
 * @param pointerY pointer position in the same pixel space as the candidates
 * @return the winning candidate's `seriesIndex`, or undefined when there are no candidates
 */
export function pickHoveredSeries(
	candidates: HoverCandidate[],
	pointerY: number
): number | undefined {
	let best: number | undefined
	let bestDistance = Number.POSITIVE_INFINITY
	for (const candidate of candidates) {
		const low = Math.min(candidate.top, candidate.bottom)
		const high = Math.max(candidate.top, candidate.bottom)
		const distance =
			pointerY < low ? low - pointerY : pointerY > high ? pointerY - high : 0
		if (distance < bestDistance) {
			best = candidate.seriesIndex
			bestDistance = distance
		}
	}
	return best
}

/**
 * Cumulative stack values of each series at one bucket, as ECharts stacks them: positive and
 * negative values pile up separately away from zero.
 *
 * @param values each series' value at the bucket in stacking order; null for none
 * @return per series the `[from, to]` value span of its segment, or null where it has no value
 */
export function stackSpans(
	values: (number | null)[]
): ([number, number] | null)[] {
	let positive = 0
	let negative = 0
	return values.map((value) => {
		if (value == null) {
			return null
		}
		if (value >= 0) {
			const span: [number, number] = [positive, positive + value]
			positive += value
			return span
		}
		const span: [number, number] = [negative, negative + value]
		negative += value
		return span
	})
}

/** Most series rows a tooltip lists before the rest collapse into a "+N more" row. */
export const maxTooltipRows = 15

/**
 * Chooses which of the value-sorted tooltip rows to list. Rows past the limit are dropped, except the
 * highlighted one, which always stays visible: it takes the place of the last listed row.
 *
 * @param rows tooltip rows already sorted for display
 * @param highlightedSeriesIndex `seriesIndex` of the row to keep visible, if any
 * @param limit most rows to list
 * @return the listed rows in their original order and how many were left out
 */
export function capTooltipRows<T extends { seriesIndex: number }>(
	rows: T[],
	highlightedSeriesIndex: number | undefined,
	limit: number = maxTooltipRows
): { shown: T[]; hidden: number } {
	if (rows.length <= limit) {
		return { shown: rows, hidden: 0 }
	}
	const highlightedPosition = rows.findIndex(
		(row) => row.seriesIndex === highlightedSeriesIndex
	)
	const shown =
		highlightedPosition < limit
			? rows.slice(0, limit)
			: [...rows.slice(0, limit - 1), rows[highlightedPosition]]
	return { shown, hidden: rows.length - shown.length }
}
