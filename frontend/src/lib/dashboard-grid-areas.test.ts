import { describe, expect, test } from "bun:test"
import { gridAreas } from "./dashboard-grid-areas"
import type { DashboardPanel } from "./dashboards"

const stat = (id: string, x: number, y: number): DashboardPanel => ({
	id,
	title: id,
	type: "stat",
	grid: { x, y, w: 6, h: 4 },
	query: { aggregation: "count", interval: "auto" },
})

describe("gridAreas", () => {
	test("compacts the wide layout upwards", () => {
		const areas = gridAreas([stat("a", 0, 0), stat("b", 0, 9)])
		expect(areas.wide.b.y).toBe(4)
	})

	test("places every panel on every layout", () => {
		const panels = [stat("a", 0, 0), stat("b", 6, 0), stat("c", 0, 4)]
		const areas = gridAreas(panels)
		for (const panel of panels) {
			expect(areas.wide[panel.id]).toBeDefined()
			expect(areas.medium[panel.id]).toBeDefined()
			expect(areas.stacked[panel.id]).toBeDefined()
		}
	})

	test("returns the same placements for equal input", () => {
		const panels = [stat("a", 0, 0), stat("b", 6, 0)]
		expect(gridAreas(panels)).toEqual(gridAreas([...panels]))
	})
})
