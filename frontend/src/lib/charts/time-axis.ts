const minute = 60
const hour = 60 * minute
const day = 24 * hour
const year = 365 * day

/** Tick steps in seconds, smallest first; each lands on clock times or UTC midnights when counted from the epoch. */
const tickSteps = [
	1,
	2,
	5,
	10,
	15,
	30,
	minute,
	2 * minute,
	5 * minute,
	10 * minute,
	15 * minute,
	30 * minute,
	hour,
	2 * hour,
	3 * hour,
	6 * hour,
	12 * hour,
	day,
	2 * day,
	3 * day,
	5 * day,
	7 * day,
	10 * day,
	14 * day,
	30 * day,
	60 * day,
	90 * day,
	180 * day,
]

const maxTickGaps = 13

const labelPixels = 64
const labelWithYearPixels = 104

/** Whether an axis covers enough time for a month and day to be ambiguous without the year. */
export function axisNeedsYear(spanSeconds: number): boolean {
	return spanSeconds > year
}

/**
 * The fixed distance between two ticks of a time axis. ECharts' own time axis restarts its day ticks
 * at every month, which leaves uneven gaps, so charts use a plain value axis with this step instead.
 *
 * @param plotPixels drawn width of the axis
 * @param spanSeconds time covered by the axis
 * @param minimumSeconds smallest useful step, so daily points don't get hourly labels
 * @return step in seconds
 */
export function timeAxisStep(
	plotPixels: number,
	spanSeconds: number,
	minimumSeconds: number
): number {
	const pixelsPerLabel = axisNeedsYear(spanSeconds)
		? labelWithYearPixels
		: labelPixels
	const gaps = Math.min(
		maxTickGaps,
		Math.max(1, Math.floor(plotPixels / pixelsPerLabel))
	)
	const wanted = Math.max(minimumSeconds, spanSeconds / gaps)
	return (
		tickSteps.find((step) => step >= wanted) ?? Math.ceil(wanted / year) * year
	)
}
