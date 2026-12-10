import { describe, expect, test } from "bun:test"
import { reflowLayout } from "./dashboard-responsive"
import { displayPanels } from "./dashboard-rows"
import type { DashboardPanel, DataPanel, RowPanel } from "./dashboards"

const panel = (
	id: string,
	x: number,
	y: number,
	w: number,
	h = 4,
	type: DataPanel["type"] = "stat"
): DataPanel => ({
	id,
	title: id,
	type,
	grid: { x, y, w, h },
	query: { aggregation: "count", interval: "auto" },
})

const row = (id: string, y: number, collapsed = false): RowPanel => ({
	id,
	title: id,
	type: "row",
	collapsed,
	grid: { x: 0, y, w: 24, h: 1 },
})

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
		for (const [columns, perLine] of [
			[12, 3],
		]) {
			for (const count of [1, 2, 3, 5, 7]) {
				test(`${count} stat panels at ${columns} columns fill every line`, () => {
					const stats = Array.from({ length: count }, (_, index) =>
						panel(`s${index}`, (index % 4) * 6, Math.floor(index / 4) * 4, 6)
					)
					const placements = reflowLayout(
						[...stats, panel("chart", 0, 100, 24, 8, "timeseries")],
						columns
					)
					expectValid(placements, columns)
					const lines = new Map<number, number>()
					for (const stat of stats) {
						const { y, w } = placements[stat.id]
						lines.set(y, (lines.get(y) ?? 0) + w)
					}
					expect(lines.size).toBe(Math.ceil(count / perLine))
					for (const filled of lines.values()) {
						expect(filled).toBe(columns)
					}
					expect(placements.chart.w).toBe(columns)
				})
			}
		}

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

	test("24 columns keeps the saved widths", () => {
		const placements = reflowLayout(dashboard, 24)
		expectValid(placements, 24)
		expect(placements.mspt).toEqual({ x: 12, y: 4, w: 12, h: 4 })
	})

	test("rows are full width and keep their order and height", () => {
		const panels = [
			panel("a", 0, 0, 12),
			row("r1", 4),
			panel("b", 0, 5, 12),
			panel("c", 12, 5, 12),
			row("r2", 9),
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

	test("a panel never lands above the one before it", () => {
		const panels = [
			panel("tall", 0, 0, 24, 6, "timeseries"),
			panel("small", 0, 6, 6, 2),
			panel("next", 6, 6, 6, 2),
		]
		const placements = reflowLayout(panels, 12)
		expect(placements.small.y).toBe(6)
		expect(placements.next.y).toBe(6)
	})

	test("collapsed rows leave no gap", () => {
		const panels = [
			row("r1", 0, true),
			panel("a", 0, 1, 12),
			row("r2", 5),
			panel("b", 0, 6, 12),
		]
		const shown = displayPanels(panels, new Set(["r1"]))
		const placements = reflowLayout(shown, 12)
		expectValid(placements, 12)
		expect(placements.r1.y).toBe(0)
		expect(placements.r2.y).toBe(1)
		expect(placements.b.y).toBe(2)
	})
})
