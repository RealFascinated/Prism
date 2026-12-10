import type { components } from "@/api/schema"
import type { StatReduction } from "./dashboards"

type QueryResponse = components["schemas"]["QueryResponse"]

const MAX_SHOWN_CHANGE = 999

const additiveAggregations = ["count", "sum"]

/**
 * Why a stat's `reduce` cannot be used with its query, or null when it can. Mirrors the backend validator:
 * only `count` and `sum` buckets can be added or averaged (a `rate` can be averaged, not added), and not through a two-stage `inner` query. Unique
 * counts, averages and percentiles over the whole range belong in `metrics`.
 */
export function statReduceProblem(
	query: { aggregation?: string; inner?: unknown; metrics?: unknown },
	reduce: StatReduction
): string | null {
	if (query.metrics !== undefined || (reduce !== "sum" && reduce !== "avg")) {
		return null
	}
	if (query.inner !== undefined) {
		return `${reduce} cannot be used with inner; use first, last, min or max`
	}
	if (query.aggregation === "rate") {
		return reduce === "sum"
			? "sum cannot be used with rate; use avg, last, first, min or max, or the metrics form"
			: null
	}
	if (!additiveAggregations.includes(query.aggregation ?? "")) {
		return `${reduce} only works with a count or sum aggregation; use first, last, min or max`
	}
	return null
}

/**
 * Whether the bucket that is still filling holds an incomplete value for this query: only counts, sums, rates and unique
 * counts over raw events add up events that have not all arrived. Latest, min, max, averages, percentiles and any
 * `inner` query are valid in a partial bucket.
 */
export function undercountsWhileFilling(query: {
	aggregation?: string
	inner?: unknown
}): boolean {
	if (query.inner !== undefined) {
		return false
	}
	const aggregation = query.aggregation ?? ""
	return (
		additiveAggregations.includes(aggregation) ||
		aggregation === "rate" ||
		aggregation.startsWith("unique")
	)
}

/**
 * Drops the bucket that is still filling (it ends after the requested range does) when an earlier bucket exists,
 * so a "last" value is never a partial bucket. A panel whose only buckets are unfinished keeps them.
 */
function finishedValues(
	response: QueryResponse,
	rangeEndSeconds: number | undefined
): (number | null)[][] {
	const all = (response.series ?? []).map((entry) => entry.values)
	const timestamps = response.timestamps ?? []
	if (rangeEndSeconds === undefined || timestamps.length < 2) {
		return all
	}
	const step = timestamps[1] - timestamps[0]
	if (timestamps[timestamps.length - 1] + step <= rangeEndSeconds) {
		return all
	}
	return all.map((values) => values.slice(0, -1))
}

/**
 * The single number a stat panel shows: the series values reduced as the panel's `reduce`
 * says, or the one cell of a table response (a figure over the whole range). `last` skips the
 * bucket that is still filling when `rangeEndSeconds` (the requested end) falls inside it; pass it only for
 * queries where `undercountsWhileFilling` is true.
 */
export function statValue(
	response: QueryResponse,
	reduce: StatReduction,
	rangeEndSeconds?: number
): number | null {
	if (response.columns !== undefined) {
		const cell = response.rows?.[0]?.[0]
		return typeof cell === "number" ? cell : null
	}
	const toPresent = (values: (number | null)[]) =>
		values.filter((value): value is number => typeof value === "number")
	const series =
		reduce === "last"
			? finishedValues(response, rangeEndSeconds)
			: (response.series ?? []).map((entry) => entry.values)
	let present = toPresent(series.flat())
	if (present.length === 0 && reduce === "last") {
		present = toPresent(
			(response.series ?? []).flatMap((entry) => entry.values)
		)
	}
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
