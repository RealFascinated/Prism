import { describe, expect, test } from "bun:test"
import {
	displayPanels,
	firstScreenDataPanels,
	groupIntoSections,
	rowGuideSpans,
	visibleDataPanels,
} from "./dashboard-rows"
import type { DataPanel } from "./dashboards"
import { dataPanel, rowPanel } from "./test-support"

const panel = (id: string, x: number, y: number, h = 4): DataPanel =>
	dataPanel(id, { x, y, w: 6, h })

const ids = (panels: { id: string }[]) => panels.map((entry) => entry.id)

describe("groupIntoSections", () => {
	test("puts panels above the first row in leading and the rest under their row", () => {
		const sections = groupIntoSections([
			panel("c", 0, 6),
			rowPanel("r1", 4),
			panel("a", 0, 0),
			panel("d", 6, 6),
			rowPanel("r2", 10),
			panel("e", 0, 11),
		])
		expect(ids(sections.leading)).toEqual(["a"])
		expect(sections.rows.map((section) => section.row.id)).toEqual(["r1", "r2"])
		expect(ids(sections.rows[0].panels)).toEqual(["c", "d"])
		expect(ids(sections.rows[1].panels)).toEqual(["e"])
	})

	test("has no sections for a dashboard without rows, and handles an empty dashboard and consecutive rows", () => {
		const sections = groupIntoSections([panel("a", 0, 0)])
		expect(sections.rows).toEqual([])
		expect(ids(sections.leading)).toEqual(["a"])

		expect(groupIntoSections([])).toEqual({ leading: [], rows: [] })
		const consecutive = groupIntoSections([rowPanel("r1", 0), rowPanel("r2", 1)])
		expect(consecutive.rows.map((section) => section.panels.length)).toEqual([
			0, 0,
		])
	})

	test("lists a row before a panel on the same line", () => {
		const sections = groupIntoSections([panel("a", 0, 3), rowPanel("r", 3)])
		expect(ids(sections.rows[0].panels)).toEqual(["a"])
	})
})

describe("displayPanels", () => {
	const layout = [
		panel("top", 0, 0),
		rowPanel("r1", 4),
		panel("a", 0, 5),
		panel("b", 6, 5),
		panel("c", 0, 9),
		rowPanel("r2", 13),
		panel("d", 0, 14),
	]

	test("hides the members of a collapsed row and closes the gap below", () => {
		const shown = displayPanels(layout, new Set(["r1"]))
		expect(ids(shown)).toEqual(["top", "r1", "r2", "d"])
		expect(shown.find((entry) => entry.id === "r2")?.grid.y).toBe(5)
		expect(shown.find((entry) => entry.id === "d")?.grid.y).toBe(6)
	})

	test("stacks the shifts of several collapsed rows", () => {
		const shown = displayPanels(
			[...layout, rowPanel("r3", 18), panel("e", 0, 19)],
			new Set(["r1", "r2"])
		)
		expect(ids(shown)).toEqual(["top", "r1", "r2", "r3", "e"])
		expect(shown.map((entry) => entry.grid.y)).toEqual([0, 4, 5, 6, 7])
	})

	test("closes the gaps left by empty collapsed rows and consecutive rows", () => {
		const emptyRows = displayPanels(
			[rowPanel("r1", 0), rowPanel("r2", 1), panel("a", 0, 2)],
			new Set(["r1"])
		)
		expect(emptyRows.map((entry) => entry.grid.y)).toEqual([0, 1, 2])

		const gapBelow = displayPanels(
			[rowPanel("r1", 0), panel("a", 0, 3), rowPanel("r2", 10)],
			new Set(["r1"])
		)
		expect(gapBelow.map((entry) => entry.grid.y)).toEqual([0, 1])
	})
})

describe("visibleDataPanels", () => {
	test("lists only the data panels that run queries", () => {
		const panels = [
			panel("top", 0, 0),
			rowPanel("r1", 4),
			panel("a", 0, 5),
			rowPanel("r2", 9),
			panel("b", 0, 10),
		]
		expect(ids(visibleDataPanels(panels, new Set(["r1"])))).toEqual([
			"top",
			"b",
		])
		expect(ids(visibleDataPanels(panels, new Set()))).toEqual(["top", "a", "b"])
	})
})

describe("rowGuideSpans", () => {
	const placementOf =
		(panels: { id: string; grid: { y: number; h: number } }[]) =>
		(id: string) =>
			panels.find((entry) => entry.id === id)!.grid

	test("spans from under the header to the bottom of the last member", () => {
		const panels = [
			panel("lead", 0, 0),
			rowPanel("r1", 4),
			panel("a", 0, 5, 4),
			panel("b", 6, 5, 6),
			rowPanel("r2", 11),
			panel("c", 0, 12, 3),
		]
		expect(rowGuideSpans(panels, placementOf(panels))).toEqual([
			{ rowId: "r1", startY: 5, endY: 11 },
			{ rowId: "r2", startY: 12, endY: 15 },
		])
	})

	test("skips rows without members, including collapsed rows once hidden", () => {
		const panels = [
			rowPanel("r1", 0),
			rowPanel("r2", 1),
			panel("a", 0, 2),
			rowPanel("r3", 6, true),
			panel("b", 0, 7),
		]
		const shown = displayPanels(panels, new Set(["r3"]))
		expect(
			rowGuideSpans(shown, placementOf(shown)).map((span) => span.rowId)
		).toEqual(["r2"])
	})
})

describe("firstScreenDataPanels", () => {
	test("keeps the panels that start above the fold, after collapsed rows give their space back", () => {
		const panels = [
			panel("top", 0, 0),
			rowPanel("r1", 4),
			panel("hidden", 0, 5, 20),
			rowPanel("r2", 25),
			panel("moved", 0, 26),
			panel("deep", 0, 60),
		]
		expect(ids(firstScreenDataPanels(panels, new Set(["r1"])))).toEqual([
			"top",
			"moved",
		])
	})
})
