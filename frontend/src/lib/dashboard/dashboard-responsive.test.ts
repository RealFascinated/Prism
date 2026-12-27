import { describe, expect, test } from "bun:test"
import { reflowLayout } from "@/lib/dashboard/dashboard-responsive"
import type { DashboardPanel, DataPanel } from "@/lib/dashboard/dashboards"
import { dataPanel, rowPanel } from "@/lib/test-support"

const panel = (
	id: string,
	x: number,
	y: number,
	w: number,
	h = 4,
	type: DataPanel["type"] = "stat"
): DataPanel => dataPanel(id, { x, y, w, h }, type)

/** No two placements overlap and none leaves the grid. */
function expectValid(
	placements: Record<string, { x: number; y: number; w: number; h: number }>,
	columns: number
) {
	const items = Object.values(placements)
	for (const [index, a] of items.entries()) {
		expect(a.x).toBeGreaterThanOrEqual(0)
		expect(a.x + a.w).toBeLessThanOrEqual(columns)
		for (const b of items.slice(index + 1)) {
			const overlaps =
				a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h
			expect(overlaps).toBe(false)
		}
	}
}

describe("reflowLayout", () => {
	const dashboard: DashboardPanel[] = [
		panel("s1", 0, 0, 6),
		panel("s2", 6, 0, 6),
		panel("s3", 12, 0, 6),
		panel("s4", 18, 0, 6),
		panel("tps", 0, 4, 12, 8, "timeseries"),
		panel("mspt", 12, 4, 12, 4, "timeseries"),
		panel("joins", 12, 8, 12, 4, "timeseries"),
	]

	test("12 columns puts three stat panels on a line and scales the rest", () => {
		const placements = reflowLayout(dashboard, 12)
		expectValid(placements, 12)
		expect(placements.s1).toEqual({ x: 0, y: 0, w: 4, h: 4 })
		expect(placements.s3).toEqual({ x: 8, y: 0, w: 4, h: 4 })
		expect(placements.s4).toEqual({ x: 0, y: 4, w: 12, h: 4 })
		expect(placements.tps.w).toBe(6)
		expect(placements.mspt.w).toBe(6)
		expect(placements.tps.y).toBeGreaterThanOrEqual(placements.s4.y)
	})

	test("1 column stacks every panel full width in reading order", () => {
		const placements = reflowLayout(dashboard, 1)
		expectValid(placements, 1)
		const ordered = Object.entries(placements).sort(
			([, a], [, b]) => a.y - b.y || a.x - b.x
		)
		expect(ordered.map(([id]) => id)).toEqual([
			"s1",
			"s2",
			"s3",
			"s4",
			"tps",
			"mspt",
			"joins",
		])
		for (const id of ["s1", "s2", "s3", "s4"]) {
			expect(placements[id]).toMatchObject({ x: 0, w: 1, h: 4 })
		}
		for (const id of ["tps", "mspt", "joins"]) {
			expect(placements[id]).toMatchObject({ x: 0, w: 1 })
			expect(placements[id].h).toBeGreaterThanOrEqual(8)
		}
	})

	describe("stat runs leave no empty cells", () => {
		test("each run of stat panels is filled separately", () => {
			const placements = reflowLayout(
				[
					panel("a", 0, 0, 6),
					panel("b", 0, 4, 24, 8, "timeseries"),
					panel("c", 0, 12, 6),
					panel("d", 6, 12, 6),
				],
				12
			)
			expect(placements.a.w).toBe(12)
			expect(placements.c.w).toBe(6)
			expect(placements.d.w).toBe(6)
		})
	})

	test("rows are full width and keep their order and height", () => {
		const panels = [
			panel("a", 0, 0, 12),
			rowPanel("r1", 4),
			panel("b", 0, 5, 12),
			panel("c", 12, 5, 12),
			rowPanel("r2", 9),
			panel("d", 0, 10, 24),
		]
		for (const columns of [12, 1]) {
			const placements = reflowLayout(panels, columns)
			expectValid(placements, columns)
			expect(placements.r1.w).toBe(columns)
			expect(placements.r2.w).toBe(columns)
			expect(placements.r1.h).toBe(1)
			expect(placements.a.y).toBeLessThan(placements.r1.y)
			expect(placements.r1.y).toBeLessThan(placements.b.y)
			expect(placements.c.y).toBeLessThan(placements.r2.y)
			expect(placements.r2.y).toBeLessThan(placements.d.y)
		}
	})

	test("a panel never lands above the one before it, even beside a taller one", () => {
		// At 12 columns: "tall" fills columns 0-5 down to y=8; "prior" is 7 wide so it
		// sits below it at y=8 and leaves columns 7-11 open from y=0. "small" fits that
		// gap, but it must still wait for "prior".
		const panels = [
			panel("tall", 0, 0, 12, 8, "timeseries"),
			panel("prior", 0, 1, 14, 4, "timeseries"),
			panel("small", 0, 2, 8, 4, "pie"),
		]
		const placements = reflowLayout(panels, 12)
		expectValid(placements, 12)
		expect(placements.prior.y).toBe(8)
		expect(placements.small.y).toBe(8)
	})
})
