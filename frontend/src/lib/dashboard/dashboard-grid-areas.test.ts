import { describe, expect, test } from "bun:test"
import { gridAreas } from "@/lib/dashboard/dashboard-grid-areas"
import { dataPanel } from "@/lib/test-support"

const stat = (id: string, x: number, y: number) =>
	dataPanel(id, { x, y, w: 6, h: 4 })

describe("gridAreas", () => {
	test("compacts the wide layout upwards", () => {
		const areas = gridAreas([stat("a", 0, 0), stat("b", 0, 9)])
		expect(areas.wide.b.y).toBe(4)
	})
})
