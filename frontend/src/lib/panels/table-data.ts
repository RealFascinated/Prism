import type { components } from "@/api/schema"
import type { DataPanel } from "@/lib/dashboard/dashboards"

type QueryResponse = components["schemas"]["QueryResponse"]

type TableColumn = { key: string; type: "group" | "metric" }

export type TableData = {
	columns: TableColumn[]
	rows: (string | number | null)[][]
	totalRows: number
	truncated: boolean
	elapsedMs: number
}

/** The metric column an older single-aggregation table shows its value in. */
export const singleValueKey = "value"

/**
 * Collapses one series to a single number. Counts and sums add up; min, max
 * and latest keep their meaning; other aggregations average the buckets.
 * An actor response with an unavailable bucket has no total or average, since
 * the missing days would be left out of it without a trace.
 */
function reduceValues(
	aggregation: string | undefined,
	values: (number | null)[],
	hasCoverage: boolean
): number | null {
	const present = values.filter((value): value is number => value !== null)
	if (present.length === 0) {
		return null
	}
	const keepsPresentOnly =
		aggregation === "min" || aggregation === "max" || aggregation === "latest"
	if (hasCoverage && !keepsPresentOnly && present.length < values.length) {
		return null
	}
	switch (aggregation) {
		case "count":
		case "sum":
			return present.reduce((total, value) => total + value, 0)
		case "min":
			return Math.min(...present)
		case "max":
			return Math.max(...present)
		case "latest":
			return present[present.length - 1]
		default:
			return present.reduce((total, value) => total + value, 0) / present.length
	}
}

/**
 * The table a response shows. A table-shaped response is used as it is; a
 * time-series response (a panel with a single aggregation) becomes one group
 * column per `group_by` field and one value column, highest value first.
 */
export function toTableData(
	response: QueryResponse,
	aggregation: DataPanel["query"]["aggregation"]
): TableData {
	if (response.columns && response.rows) {
		const rows = response.rows as TableData["rows"]
		return {
			columns: response.columns,
			rows,
			totalRows: response.total_rows ?? rows.length,
			truncated: response.truncated ?? false,
			elapsedMs: response.elapsed_ms,
		}
	}
	const series = response.series ?? []
	const groupKeys = [
		...new Set(series.flatMap((entry) => Object.keys(entry.group))),
	]
	const rows = series
		.map((entry) => [
			...groupKeys.map((key) => entry.group[key] ?? ""),
			reduceValues(aggregation, entry.values, response.coverage !== undefined),
		])
		.sort(
			(first, second) =>
				((second[groupKeys.length] as number | null) ?? 0) -
				((first[groupKeys.length] as number | null) ?? 0)
		)
	return {
		columns: [
			...groupKeys.map((key) => ({ key, type: "group" as const })),
			{ key: singleValueKey, type: "metric" as const },
		],
		rows,
		totalRows: rows.length,
		truncated: false,
		elapsedMs: response.elapsed_ms,
	}
}

export type TableSort = { column: number; direction: "asc" | "desc" }

/** Next sort when a header is clicked: ascending first for text, descending first for numbers. */
export function nextSort(
	current: TableSort | undefined,
	column: number,
	type: TableColumn["type"]
): TableSort | undefined {
	if (current?.column !== column) {
		return { column, direction: type === "metric" ? "desc" : "asc" }
	}
	const first = type === "metric" ? "desc" : "asc"
	return current.direction === first
		? { column, direction: first === "desc" ? "asc" : "desc" }
		: undefined
}

/** Rows ordered by a column; nulls last either way, and no sort keeps the response order. */
export function sortRows(
	rows: TableData["rows"],
	sort: TableSort | undefined,
	locale: string
): TableData["rows"] {
	if (!sort) {
		return rows
	}
	const factor = sort.direction === "asc" ? 1 : -1
	return [...rows].sort((first, second) => {
		const left = first.at(sort.column)
		const right = second.at(sort.column)
		if (left === null || left === undefined) {
			return right === null || right === undefined ? 0 : 1
		}
		if (right === null || right === undefined) {
			return -1
		}
		if (typeof left === "number" && typeof right === "number") {
			return (left - right) * factor
		}
		return String(left).localeCompare(String(right), locale) * factor
	})
}
