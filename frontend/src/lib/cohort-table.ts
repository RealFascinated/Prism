import type { components } from "@/api/schema"

export type CohortMatrixRow = components["schemas"]["CohortMatrixRow"]
export type CohortMatrixCell = components["schemas"]["CohortMatrixCell"]

/** The acquisition periods a retention matrix groups players by. */
export const cohortPeriods = ["day", "week", "month"] as const

export type CohortPeriod = (typeof cohortPeriods)[number]

/** The day offsets the return KPIs report. */
export const kpiOffsets = [1, 7, 30] as const

/** Milliseconds in one UTC day, which converts the matrix's day gaps into the interval's unit. */
const dayMilliseconds = 86_400_000

/**
 * What one cell of the matrix reads as. `pending` cells still have open windows, `immature`
 * cells have no settled player yet, `insufficient` cells have too few eligible players for a
 * rate, `empty` cells have nobody to measure, and `zero` is a measured zero.
 */
export type CohortCellState =
	"value" | "zero" | "pending" | "immature" | "insufficient" | "empty"

/**
 * Classifies one cell. A cell with an open window never shows a rate: it is pending, or immature
 * when no eligible player has settled yet. A zero is only measured when players were eligible.
 *
 * @param cell one offset of one cohort, or of the curve or a KPI
 * @param minimumCohort the smallest number of eligible players a rate needs
 */
export function classifyCohortCell(
	cell: CohortMatrixCell,
	minimumCohort: number
): CohortCellState {
	if (cell.pending > 0) {
		return cell.eligible === 0 ? "immature" : "pending"
	}
	if (cell.eligible === 0) {
		return "empty"
	}
	if (cell.eligible < minimumCohort) {
		return "insufficient"
	}
	return cell.returned === 0 ? "zero" : "value"
}

/**
 * A cell from its counts. The rate is the returned share of the eligible players, or null when
 * nobody is eligible.
 *
 * @param offset the day offset the counts belong to
 * @param returned players active on that offset
 * @param lost players who were eligible and not active on that offset
 * @param pending players whose window is still open
 */
function countsCell(
	offset: number,
	returned: number,
	lost: number,
	pending: number
): CohortMatrixCell {
	const eligible = returned + lost
	return {
		offset,
		eligible,
		returned,
		lost,
		pending,
		fraction: eligible > 0 ? returned / eligible : undefined,
	}
}

/**
 * The cell of one row at one offset. A suppressed row has no cells, so the result can be missing.
 *
 * @param row the cohort row
 * @param offset the day offset
 */
export function cellAt(
	row: CohortMatrixRow,
	offset: number
): CohortMatrixCell | undefined {
	return row.cells.find((cell) => cell.offset === offset)
}

/**
 * The weighted retention curve of a set of cohort rows. Each offset pools the players of every
 * row whose window has settled there, so a large cohort counts for more than a small one. A
 * point is never the average of the daily percentages.
 *
 * @param rows the reported cohort rows; suppressed rows carry no cells and are skipped
 * @param horizon the last offset, in days
 */
export function weightedCurve(
	rows: readonly CohortMatrixRow[],
	horizon: number
): CohortMatrixCell[] {
	const points: CohortMatrixCell[] = []
	for (let offset = 0; offset <= horizon; offset++) {
		let returned = 0
		let lost = 0
		for (const row of rows) {
			const cell = cellAt(row, offset)
			if (cell === undefined || cell.pending > 0) {
				continue
			}
			returned += cell.returned
			lost += cell.lost
		}
		points.push(countsCell(offset, returned, lost, 0))
	}
	return points
}

/**
 * A return KPI at one offset, pooled over the reported rows. It has no rate while any player's
 * window at that offset is still open, so a partly open KPI is never a partial rate.
 *
 * @param rows the reported cohort rows
 * @param offset the KPI's day offset
 */
export function returnKpi(
	rows: readonly CohortMatrixRow[],
	offset: number
): CohortMatrixCell {
	let returned = 0
	let lost = 0
	let pending = 0
	for (const row of rows) {
		const cell = cellAt(row, offset)
		if (cell === undefined) {
			continue
		}
		returned += cell.returned
		lost += cell.lost
		pending += cell.pending
	}
	const kpi = countsCell(offset, returned, lost, pending)
	return pending > 0 ? { ...kpi, fraction: undefined } : kpi
}

/**
 * The rows of one group, such as one join domain, across every period.
 *
 * @param rows the cohort rows
 * @param group the group label the rows carry
 */
export function rowsOfGroup(
	rows: readonly CohortMatrixRow[],
	group: string
): CohortMatrixRow[] {
	return rows.filter((row) => row.group === group)
}

/** A group with the players it entered with across the reported periods. */
export type CohortGroupSummary = {
	group: string
	entrants: number
}

/**
 * The groups of a matrix in the order they first appear, each with its entrants summed over the
 * reported periods. Suppressed rows are left out, so a hidden cohort never appears as a chip.
 *
 * @param rows the cohort rows
 */
export function groupSummaries(
	rows: readonly CohortMatrixRow[]
): CohortGroupSummary[] {
	const summaries = new Map<string, number>()
	for (const row of rows) {
		if (row.suppressed) {
			continue
		}
		summaries.set(
			row.group,
			(summaries.get(row.group) ?? 0) + (row.entrants ?? 0)
		)
	}
	return [...summaries].map(([group, entrants]) => ({ group, entrants }))
}

/**
 * The state of the whole matrix. The page explains each state instead of drawing an empty table.
 *
 * @param status the matrix's coverage status
 * @param rows the cohort rows
 * @param enteredPlayers players who entered in the range, or null while unknown
 */
export type MatrixPageState =
	"building" | "no-entrants" | "insufficient-sample" | "ready"

/**
 * Tells which state the matrix is in. A history still being built wins; then nobody entering in
 * the range; then every cohort falling under the minimum.
 *
 * @param status the matrix's coverage status
 * @param rows the cohort rows
 * @param enteredPlayers players who entered in the range, or null while unknown
 */
export function matrixPageState(
	status: string,
	rows: readonly CohortMatrixRow[],
	enteredPlayers: number | null
): MatrixPageState {
	if (status === "building") {
		return "building"
	}
	if (enteredPlayers === 0) {
		return "no-entrants"
	}
	if (rows.every((row) => row.suppressed)) {
		return "insufficient-sample"
	}
	return "ready"
}

/**
 * The last UTC day of a period that starts on `periodStart`: the day itself, the Sunday ending a
 * Monday-start week, or the last day of the month.
 *
 * @param periodStart the period's first day, as YYYY-MM-DD
 * @param period the period kind
 */
export function cohortPeriodEnd(
	periodStart: string,
	period: CohortPeriod
): string {
	const start = new Date(`${periodStart}T00:00:00Z`)
	if (period === "day") {
		return periodStart
	}
	if (period === "week") {
		start.setUTCDate(start.getUTCDate() + 6)
		return start.toISOString().slice(0, 10)
	}
	const lastDay = new Date(
		Date.UTC(start.getUTCFullYear(), start.getUTCMonth() + 1, 0)
	)
	return lastDay.toISOString().slice(0, 10)
}

/**
 * Whether the retained history starts after the range's first day, so the range asks for cohorts
 * that were never retained.
 *
 * @param historyFrom the first retained day, as YYYY-MM-DD, or undefined before the first build
 * @param rangeFrom the range start, as an ISO-8601 instant
 */
export function startsBeforeHistory(
	historyFrom: string | undefined,
	rangeFrom: string
): boolean {
	return historyFrom !== undefined && rangeFrom.slice(0, 10) < historyFrom
}

/**
 * The average return interval in days, from the milliseconds the query returns.
 *
 * @param milliseconds the mean gap between an actor's returns, or null when no actor returned
 */
export function returnIntervalDays(
	milliseconds: number | null | undefined
): number | null {
	if (milliseconds === null || milliseconds === undefined) {
		return null
	}
	return milliseconds / dayMilliseconds
}
