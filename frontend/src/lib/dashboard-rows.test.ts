import { describe, expect, test } from "bun:test"
import {
	displayPanels,
	groupIntoSections,
	rowGuideSpans,
	rowMembers,
	savedCollapsedRows,
	visibleDataPanels,
} from "./dashboard-rows"
import type { DataPanel, RowPanel } from "./dashboards"

const panel = (id: string, x: number, y: number, h = 4): DataPanel => ({
	id,
	title: id,
	type: "stat",
	grid: { x, y, w: 6, h },
	query: { aggregation: "count", interval: "auto" },
})

const row = (id: string, y: number, collapsed = false): RowPanel => ({
	id,
	title: id,
	type: "row",
	collapsed,
	grid: { x: 0, y, w: 24, h: 1 },
})

const ids = (panels: { id: string }[]) => panels.map((entry) => entry.id)

describe("groupIntoSections", () => {
	test("puts panels above the first row in leading and the rest under their row", () => {
		const sections = groupIntoSections([
			panel("c", 0, 6),
			row("r1", 4),
			panel("a", 0, 0),
			panel("d", 6, 6),
			row("r2", 10),
			panel("e", 0, 11),
		])
		expect(ids(sections.leading)).toEqual(["a"])
		expect(sections.rows.map((section) => section.row.id)).toEqual(["r1", "r2"])
		expect(ids(sections.rows[0].panels)).toEqual(["c", "d"])
		expect(ids(sections.rows[1].panels)).toEqual(["e"])
	})

	test("has no sections for a dashboard without rows", () => {
		const sections = groupIntoSections([panel("a", 0, 0)])
		expect(sections.rows).toEqual([])
		expect(ids(sections.leading)).toEqual(["a"])
	})

	test("handles an empty dashboard and consecutive rows", () => {
		expect(groupIntoSections([])).toEqual({ leading: [], rows: [] })
		const sections = groupIntoSections([row("r1", 0), row("r2", 1)])
		expect(sections.rows.map((section) => section.panels.length)).toEqual([
			0, 0,
		])
	})

	test("lists a row before a panel on the same line", () => {
		const sections = groupIntoSections([panel("a", 0, 3), row("r", 3)])
		expect(ids(sections.rows[0].panels)).toEqual(["a"])
	})
})

describe("rowMembers", () => {
	test("returns the panels under the row, and none for an unknown id", () => {
		const panels = [
			row("r1", 0),
			panel("a", 0, 1),
			row("r2", 5),
			panel("b", 0, 6),
		]
		expect(ids(rowMembers(panels, "r1"))).toEqual(["a"])
		expect(rowMembers(panels, "a")).toEqual([])
	})
})

describe("savedCollapsedRows", () => {
	test("collects the rows saved as collapsed", () => {
		const collapsed = savedCollapsedRows([
			row("r1", 0, true),
			row("r2", 5),
			panel("a", 0, 1),
		])
		expect([...collapsed]).toEqual(["r1"])
	})
})

describe("displayPanels", () => {
	const layout = [
		panel("top", 0, 0),
		row("r1", 4),
		panel("a", 0, 5),
		panel("b", 6, 5),
		panel("c", 0, 9),
		row("r2", 13),
		panel("d", 0, 14),
	]

	test("returns every panel in reading order when nothing is collapsed", () => {
		expect(ids(displayPanels(layout, new Set()))).toEqual([
			"top",
			"r1",
			"a",
			"b",
			"c",
			"r2",
			"d",
		])
	})

	test("hides the members of a collapsed row and closes the gap below", () => {
		const shown = displayPanels(layout, new Set(["r1"]))
		expect(ids(shown)).toEqual(["top", "r1", "r2", "d"])
		expect(shown.find((entry) => entry.id === "r2")?.grid.y).toBe(5)
		expect(shown.find((entry) => entry.id === "d")?.grid.y).toBe(6)
	})

	test("collapses the last row without moving anything", () => {
		const shown = displayPanels(layout, new Set(["r2"]))
		expect(ids(shown)).toEqual(["top", "r1", "a", "b", "c", "r2"])
		expect(shown.map((entry) => entry.grid.y)).toEqual([0, 4, 5, 5, 9, 13])
	})

	test("stacks the shifts of several collapsed rows", () => {
		const shown = displayPanels(
			[...layout, row("r3", 18), panel("e", 0, 19)],
			new Set(["r1", "r2"])
		)
		expect(ids(shown)).toEqual(["top", "r1", "r2", "r3", "e"])
		expect(shown.map((entry) => entry.grid.y)).toEqual([0, 4, 5, 6, 7])
	})

	test("handles a collapsed row with no members and consecutive rows", () => {
		const panels = [row("r1", 0), row("r2", 1), panel("a", 0, 2)]
		const shown = displayPanels(panels, new Set(["r1"]))
		expect(shown.map((entry) => entry.grid.y)).toEqual([0, 1, 2])
	})

	test("removes the gap between a collapsed row and the next row", () => {
		const shown = displayPanels(
			[row("r1", 0), panel("a", 0, 3), row("r2", 10)],
			new Set(["r1"])
		)
		expect(shown.map((entry) => entry.grid.y)).toEqual([0, 1])
	})

	test("never collapses panels above the first row", () => {
		const shown = displayPanels(layout, new Set(["r1", "r2"]))
		expect(ids(shown)).toEqual(["top", "r1", "r2"])
	})

	test("does not change the input", () => {
		const copy = structuredClone(layout)
		displayPanels(layout, new Set(["r1"]))
		expect(layout).toEqual(copy)
	})
})

describe("visibleDataPanels", () => {
	test("lists only the data panels that run queries", () => {
		const panels = [
			panel("top", 0, 0),
			row("r1", 4),
			panel("a", 0, 5),
			row("r2", 9),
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
			row("r1", 4),
			panel("a", 0, 5, 4),
			panel("b", 6, 5, 6),
			row("r2", 11),
			panel("c", 0, 12, 3),
		]
		expect(rowGuideSpans(panels, placementOf(panels))).toEqual([
			{ rowId: "r1", startY: 5, endY: 11 },
			{ rowId: "r2", startY: 12, endY: 15 },
		])
	})

	test("skips rows without members, including collapsed rows once hidden", () => {
		const panels = [
			row("r1", 0),
			row("r2", 1),
			panel("a", 0, 2),
			row("r3", 6, true),
			panel("b", 0, 7),
		]
		const shown = displayPanels(panels, new Set(["r3"]))
		expect(
			rowGuideSpans(shown, placementOf(shown)).map((span) => span.rowId)
		).toEqual(["r2"])
	})

	test("measures with the placements it is given", () => {
		const panels = [row("r1", 0), panel("a", 0, 1, 4)]
		const stacked = { r1: { y: 0, h: 1 }, a: { y: 1, h: 8 } }
		expect(rowGuideSpans(panels, (id) => stacked[id as "r1" | "a"])).toEqual([
			{ rowId: "r1", startY: 1, endY: 9 },
		])
	})
})
