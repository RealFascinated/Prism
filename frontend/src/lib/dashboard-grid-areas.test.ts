import { describe, expect, test } from "bun:test"
import { gridAreas, mediumColumns } from "./dashboard-grid-areas"
import { stackedColumns } from "./dashboard-responsive"
import { dataPanel } from "./test-support"

const stat = (id: string, x: number, y: number) =>
	dataPanel(id, { x, y, w: 6, h: 4 })

describe("gridAreas", () => {
	test("compacts the wide layout upwards", () => {
		const areas = gridAreas([stat("a", 0, 0), stat("b", 0, 9)])
		expect(areas.wide.b.y).toBe(4)
	})

	test("places every panel inside the columns of each layout", () => {
		const areas = gridAreas([stat("a", 0, 0), stat("b", 6, 0), stat("c", 0, 4)])
		expect(areas.wide.a).toMatchObject({ x: 0, y: 0, w: 6, h: 4 })
		expect(areas.wide.b).toMatchObject({ x: 6, y: 0, w: 6, h: 4 })
		expect(areas.wide.c).toMatchObject({ x: 0, y: 4, w: 6, h: 4 })
		const panelIds = ["a", "b", "c"]
		for (const [layout, columns] of [
			[areas.medium, mediumColumns],
			[areas.stacked, stackedColumns],
		] as const) {
			for (const id of panelIds) {
				expect(layout[id].x + layout[id].w).toBeLessThanOrEqual(columns)
			}
		}
	})
})
