import { formatChange } from "@/lib/stat"

/** Row label for data with no join domain; a real row, not a missing value. */
export const unattributedLabel = "Unattributed"

/** Row label for data with no country; a real row, not a missing value. */
export const unknownLabel = "Unknown"

/** Summary figures of one series. Every figure is null when the data does not allow it. */
export type SeriesSummary = {
	now: number | null
	peak: number | null
	low: number | null
	median: number | null
	/** Change of the average against the previous period, as formatChange writes it. */
	change: string | null
}

/**
 * A ratio of two counts. Null when either side is unknown or the denominator is zero, so an
 * unknown or empty base never reads as 0%.
 */
export function ratioOf(
	numerator: number | null,
	denominator: number | null
): number | null {
	if (numerator === null || denominator === null || denominator === 0) {
		return null
	}
	return numerator / denominator
}

/**
 * Whether the newest data point is older than the threshold. An unknown newest time is not
 * reported as stale, because nothing shows it is old.
 *
 * @param newestSeconds epoch seconds of the newest data point, or null when unknown
 * @param nowMilliseconds the time the page resolved its range at, epoch milliseconds
 * @param thresholdMilliseconds how old the newest data may be before it is stale
 */
export function isStale(
	newestSeconds: number | null,
	nowMilliseconds: number,
	thresholdMilliseconds: number
): boolean {
	if (newestSeconds === null) {
		return false
	}
	return nowMilliseconds - newestSeconds * 1000 > thresholdMilliseconds
}

/** Whether the pack lists a preset ID; an absent preset is off, not zero. */
export function hasPreset(
	presets: readonly { id?: string }[],
	presetId: string
): boolean {
	return presets.some((preset) => preset.id === presetId)
}

/**
 * Now, peak, low, median and the change of a series. Null points are unknown and are left
 * out of peak, low, median and the average; `now` is the newest point, null when it is unknown.
 *
 * @param values one point per bucket, oldest first
 * @param previousValues the same series over the previous period, for the change
 */
export function summarizeSeries(
	values: readonly (number | null)[],
	previousValues: readonly (number | null)[] = []
): SeriesSummary {
	const present = values.filter((value): value is number => value !== null)
	const previousPresent = previousValues.filter(
		(value): value is number => value !== null
	)
	const sorted = [...present].sort((first, second) => first - second)
	return {
		now: values.at(-1) ?? null,
		peak: sorted.at(-1) ?? null,
		low: sorted.at(0) ?? null,
		median: median(sorted),
		change: formatChange(average(present), average(previousPresent)),
	}
}

/** The middle of a sorted list; the mean of the two middle values for an even count. */
function median(sorted: readonly number[]): number | null {
	if (sorted.length === 0) {
		return null
	}
	const middle = Math.floor(sorted.length / 2)
	return sorted.length % 2 === 1
		? sorted[middle]
		: (sorted[middle - 1] + sorted[middle]) / 2
}

/** The mean of the values, or null when there are none. */
function average(values: readonly number[]): number | null {
	if (values.length === 0) {
		return null
	}
	return values.reduce((total, value) => total + value, 0) / values.length
}

/**
 * The rows that match the selected filter values. Nothing selected keeps every row.
 *
 * @param getValue the filter value of a row, such as its server or domain
 */
export function narrowRows<TRow>(
	rows: readonly TRow[],
	getValue: (row: TRow) => string,
	selected: readonly string[]
): TRow[] {
	if (selected.length === 0) {
		return [...rows]
	}
	return rows.filter((row) => selected.includes(getValue(row)))
}
