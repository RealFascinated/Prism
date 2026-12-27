import { describe, expect, test } from "bun:test"
import {
	type CohortMatrixCell,
	type CohortMatrixRow,
	classifyCohortCell,
	cohortPeriodEnd,
	matrixPageState,
	returnIntervalDays,
	returnKpi,
	weightedCurve,
} from "@/lib/games/cohort-table"

/** A cell with the given counts; the rate is derived the way the backend reports it. */
function cell(
	offset: number,
	returned: number,
	lost: number,
	pending = 0
): CohortMatrixCell {
	const eligible = returned + lost
	return {
		offset,
		eligible,
		returned,
		lost,
		pending,
		fraction: pending === 0 && eligible > 0 ? returned / eligible : undefined,
	}
}

/** A reported cohort row whose cells are the given ones. */
function row(
	periodStart: string,
	entrants: number,
	cells: CohortMatrixCell[],
	group = "all"
): CohortMatrixRow {
	return {
		period_start: periodStart,
		group,
		entrants,
		suppressed: false,
		cells,
	}
}

describe("weightedCurve", () => {
	test("pools unequal cohorts by player count instead of averaging their rates", () => {
		const large = row("2026-01-05", 100, [cell(0, 100, 0), cell(1, 50, 50)])
		const small = row("2026-01-12", 10, [cell(0, 10, 0), cell(1, 9, 1)])

		const [, day1] = weightedCurve([large, small], 1)

		expect(day1.fraction).toBeCloseTo(59 / 110, 10)
	})

	test("leaves an offset out of the rows whose window is still open there", () => {
		const settled = row("2026-01-05", 10, [cell(0, 10, 0), cell(1, 4, 6)])
		const open = row("2026-01-12", 10, [cell(0, 10, 0), cell(1, 9, 0, 1)])

		const [, day1] = weightedCurve([settled, open], 1)

		expect(day1.returned).toBe(4)
		expect(day1.fraction).toBeCloseTo(0.4, 10)
	})
})

describe("classifyCohortCell", () => {
	const minimumCohort = 20

	test("tells a rate, a measured zero, an open window and missing players apart", () => {
		expect(classifyCohortCell(cell(1, 15, 5), minimumCohort)).toBe("value")
		expect(classifyCohortCell(cell(1, 0, 25), minimumCohort)).toBe("zero")
		expect(classifyCohortCell(cell(1, 3, 2, 5), minimumCohort)).toBe("pending")
		expect(classifyCohortCell(cell(30, 0, 0, 12), minimumCohort)).toBe(
			"immature"
		)
		expect(classifyCohortCell(cell(1, 0, 0), minimumCohort)).toBe("empty")
		expect(classifyCohortCell(cell(1, 3, 7), minimumCohort)).toBe(
			"insufficient"
		)
	})
})

describe("returnKpi", () => {
	test("has no rate while any player's window at that offset is open", () => {
		const rows = [
			row("2026-01-05", 20, [cell(0, 20, 0), cell(7, 8, 2), cell(1, 0, 0)]),
			row("2026-01-12", 20, [cell(0, 20, 0), cell(7, 0, 0, 20)]),
		]

		const kpi = returnKpi(rows, 7)

		expect(kpi.fraction).toBeUndefined()
		expect(kpi.pending).toBe(20)
		expect(kpi.returned).toBe(8)
		expect(kpi.lost).toBe(2)
	})

	test("is a rate once every player at that offset has settled", () => {
		const rows = [row("2026-01-05", 20, [cell(0, 20, 0), cell(7, 8, 12)])]

		expect(returnKpi(rows, 7).fraction).toBeCloseTo(0.4, 10)
	})
})

describe("cohortPeriodEnd", () => {
	test("ends a Monday-start week on the Sunday after it", () => {
		expect(cohortPeriodEnd("2026-01-05", "week")).toBe("2026-01-11")
	})

	test("ends a month on its last day, including a leap February", () => {
		expect(cohortPeriodEnd("2028-02-01", "month")).toBe("2028-02-29")
		expect(cohortPeriodEnd("2026-01-01", "month")).toBe("2026-01-31")
	})

	test("ends a day on itself", () => {
		expect(cohortPeriodEnd("2026-03-09", "day")).toBe("2026-03-09")
	})
})

describe("matrixPageState", () => {
	const reported = [row("2026-01-05", 30, [cell(0, 30, 0)])]
	const hidden: CohortMatrixRow[] = [
		{
			period_start: "2026-01-05",
			group: "all",
			suppressed: true,
			cells: [],
		},
	]

	test("explains each state the matrix can be in", () => {
		expect(matrixPageState("building", reported, 30)).toBe("building")
		expect(matrixPageState("ok", reported, 0)).toBe("no-entrants")
		expect(matrixPageState("ok", hidden, 5)).toBe("insufficient-sample")
		expect(matrixPageState("ok", reported, 30)).toBe("ready")
	})
})

describe("returnIntervalDays", () => {
	test("converts the milliseconds of the answer to days", () => {
		expect(returnIntervalDays(2 * 86_400_000)).toBe(2)
		expect(returnIntervalDays(null)).toBeNull()
	})
})
