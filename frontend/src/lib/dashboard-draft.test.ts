import { describe, expect, test } from "bun:test"
import {
	createDraft,
	type DraftContent,
	draftReducer,
	type DraftState,
	isDraftDirty,
	seedFromView,
} from "./dashboard-draft"
import {
	displayPanels,
	effectiveCollapsedRows,
	groupIntoSections,
	savedCollapsedRows,
} from "./dashboard-rows"
import {
	type DashboardPanel,
	type DataPanel,
	isRow,
	type RowPanel,
} from "./dashboards"

const panel = (id: string, y: number): DataPanel => ({
	id,
	title: id,
	type: "timeseries",
	grid: { x: 0, y, w: 12, h: 8 },
	query: { aggregation: "count", interval: "auto" },
})

const rowAt = (id: string, y: number): RowPanel => ({
	id,
	title: id,
	type: "row",
	collapsed: false,
	grid: { x: 0, y, w: 24, h: 1 },
})

const content = (panels: DashboardPanel[]): DraftContent => ({
	name: "Example",
	time: { from: "now-24h", to: "now" },
	refresh: "off",
	sharedCrosshair: false,
	variables: [],
	panels,
})

const dataAt = (state: DraftState, index: number): DataPanel => {
	const found = state.panels[index]
	if (isRow(found)) {
		throw new Error(`panel ${index} is a row`)
	}
	return found
}

const start = () => createDraft(content([panel("a", 0), panel("b", 8)]))

describe("draftReducer", () => {
	test("starts clean", () => {
		expect(isDraftDirty(start())).toBe(false)
	})

	test("adds a panel below the existing ones with the event's query", () => {
		const next = draftReducer(start(), {
			type: "add",
			panelType: "stat",
			eventName: "signup",
			id: "new1",
		})
		const added = dataAt(next, 2)
		expect(added.type).toBe("stat")
		expect(added.grid).toEqual({ x: 0, y: 16, w: 6, h: 4 })
		expect(added.query.event_name).toBe("signup")
		expect(isDraftDirty(next)).toBe(true)
	})

	test("adds a starter panel counting every event when no event is known", () => {
		const next = draftReducer(start(), {
			type: "add",
			panelType: "table",
			eventName: undefined,
			id: "new2",
		})
		expect(dataAt(next, 2).query.event_name).toBeUndefined()
		expect(dataAt(next, 2).query.filters).toHaveLength(1)
	})

	test("duplicates with a new id at the bottom", () => {
		const next = draftReducer(start(), { type: "duplicate", id: "a" })
		const copy = dataAt(next, 2)
		expect(copy.id).not.toBe("a")
		expect(copy.title).toBe("a (copy)")
		expect(copy.grid.y).toBe(16)
		expect(copy.query).toEqual(dataAt(next, 0).query)
		expect(copy.query).not.toBe(dataAt(next, 0).query)
	})

	test("deletes a panel", () => {
		const next = draftReducer(start(), { type: "delete", id: "a" })
		expect(next.panels.map((item) => item.id)).toEqual(["b"])
		expect(isDraftDirty(next)).toBe(true)
	})

	test("moves and resizes panels", () => {
		const next = draftReducer(start(), {
			type: "move",
			placements: [{ id: "b", x: 12, y: 0, w: 6, h: 4 }],
		})
		expect(next.panels[1].grid).toEqual({ x: 12, y: 0, w: 6, h: 4 })
		expect(next.panels[0].grid).toEqual({ x: 0, y: 0, w: 12, h: 8 })
		expect(isDraftDirty(next)).toBe(true)
	})

	test("keeps the same state when nothing moved", () => {
		const state = start()
		const next = draftReducer(state, {
			type: "move",
			placements: [{ id: "a", x: 0, y: 0, w: 12, h: 8 }],
		})
		expect(next).toBe(state)
	})

	test("moving back is clean again", () => {
		const moved = draftReducer(start(), {
			type: "move",
			placements: [{ id: "a", x: 12, y: 0, w: 12, h: 8 }],
		})
		const back = draftReducer(moved, {
			type: "move",
			placements: [{ id: "a", x: 0, y: 0, w: 12, h: 8 }],
		})
		expect(isDraftDirty(back)).toBe(false)
	})

	test("reset makes the given panels the saved baseline", () => {
		const dirty = draftReducer(start(), { type: "delete", id: "a" })
		const next = draftReducer(dirty, {
			type: "reset",
			content: content(dirty.panels),
		})
		expect(isDraftDirty(next)).toBe(false)
	})

	test("adds the panel with the given id", () => {
		const next = draftReducer(start(), {
			type: "add",
			panelType: "stat",
			eventName: "signup",
			id: "fixed",
		})
		expect(next.panels[2].id).toBe("fixed")
	})

	test("updatePanel changes title, type and query but keeps the position", () => {
		const next = draftReducer(start(), {
			type: "updatePanel",
			id: "a",
			changes: {
				title: "Signups",
				type: "stat",
				query: { event_name: "signup", aggregation: "count" },
			},
		})
		expect(dataAt(next, 0).title).toBe("Signups")
		expect(dataAt(next, 0).type).toBe("stat")
		expect(dataAt(next, 0).query.event_name).toBe("signup")
		expect(next.panels[0].grid).toEqual({ x: 0, y: 0, w: 12, h: 8 })
		expect(isDraftDirty(next)).toBe(true)
	})

	test("updatePanel grows a panel to the minimum size of its new type", () => {
		const small = draftReducer(start(), {
			type: "move",
			placements: [{ id: "a", x: 0, y: 0, w: 6, h: 4 }],
		})
		const next = draftReducer(small, {
			type: "updatePanel",
			id: "a",
			changes: { type: "table" },
		})
		expect(next.panels[0].grid.w).toBeGreaterThanOrEqual(6)
		expect(next.panels[0].grid.h).toBeGreaterThanOrEqual(4)
	})

	test("updatePanel ignores an unknown id", () => {
		const next = draftReducer(start(), {
			type: "updatePanel",
			id: "missing",
			changes: { title: "x" },
		})
		expect(isDraftDirty(next)).toBe(false)
	})

	test("settings changes make the draft dirty and revert cleanly", () => {
		const renamed = draftReducer(start(), { type: "setName", name: "Other" })
		expect(renamed.name).toBe("Other")
		expect(isDraftDirty(renamed)).toBe(true)
		const back = draftReducer(renamed, { type: "setName", name: "Example" })
		expect(isDraftDirty(back)).toBe(false)
		const refreshed = draftReducer(start(), {
			type: "setRefresh",
			refresh: "30s",
		})
		expect(refreshed.refresh).toBe("30s")
		const ranged = draftReducer(start(), {
			type: "setTime",
			time: { from: "now-7d", to: "now" },
		})
		expect(ranged.time.from).toBe("now-7d")
	})

	test("adds, edits and deletes variables", () => {
		const added = draftReducer(start(), {
			type: "addVariable",
			variable: { name: "country", property: "country" },
		})
		expect(added.variables).toHaveLength(1)
		const edited = draftReducer(added, {
			type: "updateVariable",
			name: "country",
			variable: { name: "country", property: "geo", default: "NL" },
		})
		expect(edited.variables[0]).toEqual({
			name: "country",
			property: "geo",
			default: "NL",
		})
		const deleted = draftReducer(edited, {
			type: "deleteVariable",
			name: "country",
		})
		expect(deleted.variables).toEqual([])
		expect(isDraftDirty(deleted)).toBe(false)
	})

	test("renaming a variable updates filters that read it", () => {
		const withFilter = draftReducer(start(), {
			type: "updatePanel",
			id: "a",
			changes: {
				query: {
					aggregation: "count",
					event_name: "signup",
					filters: [{ property: "country", op: "eq", value: "${country}" }],
				},
			},
		})
		const withVariable = draftReducer(withFilter, {
			type: "addVariable",
			variable: { name: "country", property: "country" },
		})
		const next = draftReducer(withVariable, {
			type: "updateVariable",
			name: "country",
			variable: { name: "region", property: "country" },
		})
		expect(dataAt(next, 0).query.filters?.[0].value).toBe("${region}")
		expect(next.variables[0].name).toBe("region")
	})

	test("renames a series of a multi-aggregation panel", () => {
		const multi = draftReducer(start(), {
			type: "updatePanel",
			id: "a",
			changes: {
				query: {
					event_name: "request",
					interval: "5m",
					metrics: [{ key: "p95", aggregation: "p95", property: "ms" }],
				},
			},
		})
		const renamed = draftReducer(multi, {
			type: "renameColumn",
			id: "a",
			key: "p95",
			label: "95th percentile",
		})
		expect(dataAt(renamed, 0).display?.columns).toEqual({
			p95: { label: "95th percentile" },
		})
		expect(dataAt(renamed, 0).query.metrics).toHaveLength(1)
	})

	test("renames a column in the draft only", () => {
		const renamed = draftReducer(start(), {
			type: "renameColumn",
			id: "a",
			key: "players",
			label: "People",
		})
		expect(dataAt(renamed, 1).display).toBeUndefined()
		expect(isDraftDirty(renamed)).toBe(true)
	})

	describe("rows", () => {
		const withRows = () =>
			createDraft(
				content([
					panel("top", 0),
					rowAt("r1", 8),
					panel("a", 9),
					panel("b", 17),
					rowAt("r2", 25),
					panel("c", 26),
				])
			)

		test("adds a full-width row titled New row at the top and pushes panels down", () => {
			const next = draftReducer(start(), { type: "addRow", id: "row1" })
			expect(next.panels[0]).toEqual({
				id: "row1",
				title: "New row",
				type: "row",
				collapsed: false,
				grid: { x: 0, y: 0, w: 24, h: 1 },
			})
			expect(next.panels.slice(1).map((item) => item.grid.y)).toEqual([1, 9])
			expect(isDraftDirty(next)).toBe(true)
		})

		test("a new row takes every panel below it, even with rows already there", () => {
			const next = draftReducer(withRows(), { type: "addRow", id: "row1" })
			const sections = groupIntoSections(next.panels)
			expect(sections.leading).toEqual([])
			expect(sections.rows.map((section) => section.row.id)).toEqual([
				"row1",
				"r1",
				"r2",
			])
			expect(sections.rows[0].panels.map((item) => item.id)).toEqual(["top"])
		})

		test("moving a row moves its panels with it", () => {
			const next = draftReducer(withRows(), {
				type: "moveRow",
				id: "r1",
				y: 34,
			})
			const byId = Object.fromEntries(
				next.panels.map((item) => [item.id, item.grid.y])
			)
			expect(byId).toMatchObject({ top: 0, r2: 8, c: 9, r1: 17, a: 18, b: 26 })
		})

		test("dropping a row inside its own block changes nothing", () => {
			const initial = withRows()
			const next = draftReducer(initial, { type: "moveRow", id: "r1", y: 12 })
			expect(next.panels.map((item) => item.grid.y)).toEqual(
				initial.panels.map((item) => item.grid.y)
			)
		})

		test("collapsing a row in the editor is saved with the draft and hides its panels", () => {
			const next = draftReducer(withRows(), {
				type: "setRowCollapsed",
				id: "r1",
				collapsed: true,
			})
			const shown = displayPanels(next.panels, savedCollapsedRows(next.panels))
			expect(shown.map((item) => item.id)).toEqual(["top", "r1", "r2", "c"])
			expect(isDraftDirty(next)).toBe(true)
		})

		test("renames a row and ignores data panels", () => {
			const next = draftReducer(withRows(), {
				type: "renameRow",
				id: "r1",
				title: "Details",
			})
			expect(next.panels[1].title).toBe("Details")
			const untouched = draftReducer(withRows(), {
				type: "renameRow",
				id: "a",
				title: "Nope",
			})
			expect(untouched.panels[2].title).toBe("a")
		})

		test("saves the collapsed default of a row", () => {
			const next = draftReducer(withRows(), {
				type: "setRowCollapsed",
				id: "r1",
				collapsed: true,
			})
			expect(next.panels[1]).toMatchObject({ id: "r1", collapsed: true })
			expect(isDraftDirty(next)).toBe(true)
		})

		test("removes only the header and keeps its panels", () => {
			const next = draftReducer(withRows(), {
				type: "removeRow",
				id: "r1",
				withPanels: false,
			})
			expect(next.panels.map((item) => item.id)).toEqual([
				"top",
				"a",
				"b",
				"r2",
				"c",
			])
		})

		test("removes the header and its panels but not the next row's", () => {
			const next = draftReducer(withRows(), {
				type: "removeRow",
				id: "r1",
				withPanels: true,
			})
			expect(next.panels.map((item) => item.id)).toEqual(["top", "r2", "c"])
		})

		test("keeps a row full width and one unit high when it moves", () => {
			const next = draftReducer(withRows(), {
				type: "move",
				placements: [{ id: "r1", x: 5, y: 3, w: 10, h: 4 }],
			})
			expect(next.panels[1].grid).toEqual({ x: 0, y: 3, w: 24, h: 1 })
		})

		test("does not duplicate a row or change it as a data panel", () => {
			const initial = withRows()
			expect(draftReducer(initial, { type: "duplicate", id: "r1" })).toBe(
				initial
			)
			const updated = draftReducer(initial, {
				type: "updatePanel",
				id: "r1",
				changes: { title: "Changed" },
			})
			expect(updated.panels[1].title).toBe("r1")
		})
	})
})

describe("reset", () => {
	test("replaces another dashboard's panels and starts clean", () => {
		const editedA = draftReducer(start(), { type: "delete", id: "a" })
		const switched = draftReducer(editedA, {
			type: "reset",
			content: content([panel("other", 0)]),
		})
		expect(switched.panels.map((entry) => entry.id)).toEqual(["other"])
		expect(isDraftDirty(switched)).toBe(false)
	})
})

describe("seedFromView", () => {
	const saved = {
		...content([rowAt("r1", 0), panel("a", 1), rowAt("r2", 9)]),
		variables: [
			{ name: "country", property: "country", default: "NL" },
			{ name: "plan", property: "plan" },
		],
	}

	test("takes refresh, variable values and open rows from the view", () => {
		const toggled = new Set(["r1"])
		const seeded = seedFromView(saved, {
			timeRange: { from: "now-1h", to: "now" },
			refresh: "30s",
			variableValues: { country: "DE", plan: "" },
			collapsedRows: effectiveCollapsedRows(saved.panels, toggled),
		})
		expect(seeded.refresh).toBe("30s")
		expect(seeded.variables).toEqual([
			{ name: "country", property: "country", default: "DE" },
			{ name: "plan", property: "plan" },
		])
		expect(
			seeded.panels.map((entry) => isRow(entry) && entry.collapsed)
		).toEqual([true, false, false])
		expect(seeded.time).toEqual({ from: "now-1h", to: "now" })
	})

	test("leaves an unchanged view identical to the saved content", () => {
		const seeded = seedFromView(saved, {
			timeRange: saved.time,
			refresh: "off",
			variableValues: { country: "NL", plan: "" },
			collapsedRows: effectiveCollapsedRows(saved.panels, new Set()),
		})
		expect(seeded).toEqual(saved)
		expect(seeded.variables[0]).toBe(saved.variables[0])
	})

	test("setVariableValue sets and clears a default", () => {
		const state = createDraft(saved)
		const set = draftReducer(state, {
			type: "setVariableValue",
			name: "plan",
			value: "pro",
		})
		expect(set.variables[1]).toEqual({
			name: "plan",
			property: "plan",
			default: "pro",
		})
		const cleared = draftReducer(set, {
			type: "setVariableValue",
			name: "plan",
			value: "",
		})
		expect(cleared.variables[1]).toEqual({ name: "plan", property: "plan" })
	})

	test("a toggle on a collapsed row opens it", () => {
		const collapsed = [{ ...rowAt("r1", 0), collapsed: true }, panel("a", 1)]
		expect([...effectiveCollapsedRows(collapsed, new Set(["r1"]))]).toEqual([])
		expect([...effectiveCollapsedRows(collapsed, new Set())]).toEqual(["r1"])
	})
})
