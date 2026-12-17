import type { PresenceAcquisition } from "./queries/network"
import type { TimeRange } from "./time-range"

/** How old a presence answer may be before the page calls it stale. */
export const presenceStaleMilliseconds = 150_000

/**
 * How recent a window must end to be provisional: events for the last day still arrive late, so
 * their counts can still grow.
 */
export const provisionalWindowMilliseconds = 24 * 60 * 60 * 1000

/** The change of a fixed window against the window before it. */
export type WindowChange =
	| { state: "unavailable" }
	| { state: "no_baseline" }
	| { state: "change"; delta: number; percent: number }

/**
 * Whether a presence answer is older than the stale threshold at the page's time. Stale answers
 * show their last measured value with a warning instead of a live number.
 *
 * @param asOfMilliseconds the instant the answer is current at, epoch milliseconds
 * @param nowMilliseconds the time the page resolved at, epoch milliseconds
 */
export function isPresenceStale(
	asOfMilliseconds: number,
	nowMilliseconds: number
): boolean {
	return nowMilliseconds - asOfMilliseconds > presenceStaleMilliseconds
}

/**
 * Whether a window ends recently enough that its count can still change as late events arrive.
 *
 * @param windowEndMilliseconds the window's end, epoch milliseconds
 * @param nowMilliseconds the time the page resolved at, epoch milliseconds
 */
export function isWindowProvisional(
	windowEndMilliseconds: number,
	nowMilliseconds: number
): boolean {
	return nowMilliseconds - windowEndMilliseconds < provisionalWindowMilliseconds
}

/**
 * Whether a window lies entirely inside the retained history. A window that starts before the
 * history has no complete count, so its comparison is unavailable.
 *
 * @param windowStartMilliseconds the window's start, epoch milliseconds
 * @param historyFromMilliseconds the first covered instant, epoch milliseconds
 */
export function isWindowComplete(
	windowStartMilliseconds: number,
	historyFromMilliseconds: number
): boolean {
	return historyFromMilliseconds <= windowStartMilliseconds
}

/**
 * The change of a count against the count of the previous window. The delta and the percentage
 * are shown only against a non-zero, complete previous window: an empty baseline has no
 * meaningful percentage, and an incomplete one is not a real count.
 *
 * @param current the count of the window being shown, or null when unknown
 * @param previous the count of the window before it, or null when unknown
 * @param previousComplete whether the previous window lies inside the retained history
 */
export function windowChange(
	current: number | null,
	previous: number | null,
	previousComplete: boolean
): WindowChange {
	if (current === null || previous === null || !previousComplete) {
		return { state: "unavailable" }
	}
	if (previous === 0) {
		return { state: "no_baseline" }
	}
	const delta = current - previous
	return { state: "change", delta, percent: (delta / previous) * 100 }
}

/** One row of an acquisition breakdown: a group's count and its share of the scoped population. */
export type ShareRow = {
	label: string
	count: number
	share: number | null
}

/**
 * The rows of an acquisition breakdown. Shares are taken against the whole scoped population,
 * including incomplete actors, so the groups never add up to 100% of a top-N subset. The
 * remainder is its own "Other" row when it holds any actors.
 *
 * @param acquisition the grouped counts from the answer
 * @param acquisition.total every actor in the scoped set
 * @param acquisition.groups the largest groups, by count
 * @param acquisition.remainder actors in groups that were left out
 * @param otherLabel the label of the remainder row
 */
export function acquisitionRows(
	acquisition: PresenceAcquisition,
	otherLabel: string
): ShareRow[] {
	const total = acquisition.total ?? 0
	const remainder = acquisition.remainder ?? 0
	const shareOf = (count: number): number | null =>
		total > 0 ? count / total : null
	const rows: ShareRow[] = (acquisition.groups ?? []).map((group) => ({
		label: group.label ?? "",
		count: group.count ?? 0,
		share: shareOf(group.count ?? 0),
	}))
	if (remainder > 0) {
		rows.push({
			label: otherLabel,
			count: remainder,
			share: shareOf(remainder),
		})
	}
	return rows
}

/**
 * The bucket width of a presence series, in seconds. A range with a single bucket has no bucket
 * spacing to read, so its width is the whole range.
 *
 * @param timestampsMilliseconds bucket starts, epoch milliseconds, oldest first
 * @param fromMilliseconds the range start, epoch milliseconds
 * @param toMilliseconds the range end, epoch milliseconds
 */
export function bucketSecondsOf(
	timestampsMilliseconds: readonly number[],
	fromMilliseconds: number,
	toMilliseconds: number
): number {
	if (timestampsMilliseconds.length >= 2) {
		return (timestampsMilliseconds[1] - timestampsMilliseconds[0]) / 1000
	}
	return (toMilliseconds - fromMilliseconds) / 1000
}

/** A server's figures for the Servers table. Unknown figures are null, never zero. */
export type ServerFigures = {
	serverId: string
	current: number | null
	peak: number | null
	tick: number | null
}

/**
 * The server with the lowest tick rate, for the Lowest TPS figure. A server without a reading is
 * left out rather than read as zero; on a tie the server listed first wins.
 *
 * @param rows the servers in table order
 */
export function lowestTick(
	rows: readonly ServerFigures[]
): ServerFigures | undefined {
	let lowest: ServerFigures | undefined
	for (const row of rows) {
		if (row.tick === null) {
			continue
		}
		if (
			lowest?.tick === undefined ||
			lowest.tick === null ||
			row.tick < lowest.tick
		) {
			lowest = row
		}
	}
	return lowest
}

/** One day in milliseconds, the unit of the fixed comparison windows. */
const dayMilliseconds = 24 * 60 * 60 * 1000

/**
 * The two windows of the new-player comparison: the last seven days up to the pinned instant and
 * the seven days before them, both as absolute ranges so every answer reads the same instant.
 *
 * @param asOfMilliseconds the pinned instant, epoch milliseconds
 */
export function newPlayerWindows(asOfMilliseconds: number): {
	current: TimeRange
	previous: TimeRange
} {
	const at = (milliseconds: number) => new Date(milliseconds).toISOString()
	return {
		current: {
			from: at(asOfMilliseconds - 7 * dayMilliseconds),
			to: at(asOfMilliseconds),
		},
		previous: {
			from: at(asOfMilliseconds - 14 * dayMilliseconds),
			to: at(asOfMilliseconds - 7 * dayMilliseconds),
		},
	}
}
