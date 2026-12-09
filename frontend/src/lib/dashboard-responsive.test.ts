import { describe, expect, test } from "bun:test"
import { reflowLayout } from "./dashboard-responsive"
import { displayPanels } from "./dashboard-rows"
import type { DashboardPanel, DataPanel, RowPanel } from "./dashboards"

const panel = (
	id: string,
	x: number,
	y: number,
	w: number,
	h = 4
): DataPanel => ({
	id,
	title: id,
	type: "stat",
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
		panel("tps", 0, 4, 12, 8),
		panel("mspt", 12, 4, 12, 4),
		panel("joins", 12, 8, 12, 4),
	]

	test("12 columns keeps side-by-side panels together without gaps", () => {
		const placements = reflowLayout(dashboard, 12)
		expectValid(placements, 12)
		expect(placements.s1).toEqual({ x: 0, y: 0, w: 3, h: 4 })
		expect(placements.s4).toEqual({ x: 9, y: 0, w: 3, h: 4 })
		expect(placements.tps).toEqual({ x: 0, y: 4, w: 6, h: 8 })
		expect(placements.mspt).toEqual({ x: 6, y: 4, w: 6, h: 4 })
		expect(placements.joins).toEqual({ x: 6, y: 8, w: 6, h: 4 })
	})

	test("1 column stacks everything full width in reading order", () => {
		const placements = reflowLayout(dashboard, 1)
		expectValid(placements, 1)
		const ordered = Object.entries(placements).sort(([, a], [, b]) => a.y - b.y)
		expect(ordered.map(([id]) => id)).toEqual([
			"s1",
			"s2",
			"s3",
			"s4",
			"tps",
			"mspt",
			"joins",
		])
		expect(ordered.every(([, placement]) => placement.w === 1)).toBe(true)
		expect(ordered.every(([, placement]) => placement.h >= 8)).toBe(true)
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
			panel("tall", 0, 0, 24, 6),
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
