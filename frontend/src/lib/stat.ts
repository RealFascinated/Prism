import type { components } from "@/api/schema"
import type { StatReduction } from "./dashboards"

type QueryResponse = components["schemas"]["QueryResponse"]

const MAX_SHOWN_CHANGE = 999

/**
 * The single number a stat panel shows: the series values reduced as the panel's `reduce`
 * says, or the one cell of a table response (a figure over the whole range).
 */
export function statValue(
	response: QueryResponse,
	reduce: StatReduction
): number | null {
	if (response.columns !== undefined) {
		const cell = response.rows?.[0]?.[0]
		return typeof cell === "number" ? cell : null
	}
	const values = (response.series ?? []).flatMap((entry) => entry.values)
	const present = values.filter((value): value is number => value !== null)
	if (present.length === 0) {
		return null
	}
	switch (reduce) {
		case "last":
			return present[present.length - 1]
		case "first":
			return present[0]
		case "sum":
			return present.reduce((total, value) => total + value, 0)
		case "avg":
			return present.reduce((total, value) => total + value, 0) / present.length
		case "min":
			return Math.min(...present)
		case "max":
			return Math.max(...present)
	}
}

/** Whether a stat panel compares against the previous period; a "last" (now) value has nothing to compare. */
export function showsComparison(reduce: StatReduction): boolean {
	return reduce !== "last"
}

/**
 * The "vs previous period" text, or null when there is nothing meaningful to compare:
 * no previous value or a previous value of 0 (an empty window, or one the data does
 * not reach back to). Changes beyond 999% show as ">999%".
 */
export function formatChange(
	current: number | null,
	previous: number | null
): string | null {
	if (current === null || previous === null || previous === 0) {
		return null
	}
	const change = ((current - previous) / Math.abs(previous)) * 100
	const sign = change >= 0 ? "+" : "−"
	const size = Math.abs(change)
	if (size > MAX_SHOWN_CHANGE) {
		return `${sign}>${MAX_SHOWN_CHANGE}%`
	}
	return `${sign}${size.toFixed(1)}%`
}
