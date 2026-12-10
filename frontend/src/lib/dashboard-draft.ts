import { useMemo, useReducer } from "react"
import { moveRowBlock, rowMembers, withCollapsedRows } from "./dashboard-rows"
import {
	type DashboardDefinition,
	type DashboardPanel,
	type DashboardVariable,
	type DataPanel,
	gridColumns,
	isRow,
	newPanel,
	newPanelId,
	newRowId,
	panelMinSizes,
	type PanelType,
	rowSize,
} from "./dashboards"
import { withColumnLabel } from "./display"
import { renameVariableUses } from "./panel-form"

/** Everything the editor can change on a dashboard; saved as one definition and name. */
export type DraftContent = {
	name: string
	time: { from: string; to: string }
	refresh: string
	sharedCrosshair: boolean
	variables: DashboardVariable[]
	panels: DashboardPanel[]
}

export type DraftState = DraftContent & { saved: DraftContent }

export type GridPlacement = {
	id: string
	x: number
	y: number
	w: number
	h: number
}

export type PanelChanges = Partial<
	Pick<DataPanel, "title" | "type" | "query" | "display" | "description">
>

export type DraftAction =
	| { type: "reset"; content: DraftContent }
	| {
			type: "add"
			panelType: PanelType
			eventName: string | undefined
			id: string
	  }
	| { type: "duplicate"; id: string }
	| { type: "delete"; id: string }
	| { type: "addRow"; id: string }
	| { type: "renameRow"; id: string; title: string }
	| { type: "setRowCollapsed"; id: string; collapsed: boolean }
	| { type: "removeRow"; id: string; withPanels: boolean }
	| { type: "moveRow"; id: string; y: number }
	| { type: "move"; placements: GridPlacement[] }
	| { type: "updatePanel"; id: string; changes: PanelChanges }
	| { type: "renameColumn"; id: string; key: string; label: string }
	| { type: "setName"; name: string }
	| { type: "setTime"; time: { from: string; to: string } }
	| { type: "setRefresh"; refresh: string }
	| { type: "setSharedCrosshair"; sharedCrosshair: boolean }
	| { type: "setVariableValue"; name: string; value: string }
	| { type: "addVariable"; variable: DashboardVariable }
	| { type: "updateVariable"; name: string; variable: DashboardVariable }
	| { type: "deleteVariable"; name: string }

function bottomOf(panels: DashboardPanel[]) {
	return panels.reduce(
		(bottom, panel) => Math.max(bottom, panel.grid.y + panel.grid.h),
		0
	)
}

/** The editable content of a saved dashboard. */
export function contentOf(
	name: string,
	definition: DashboardDefinition
): DraftContent {
	return {
		name,
		time: definition.time,
		refresh: definition.refresh,
		sharedCrosshair: definition.shared_crosshair,
		variables: definition.variables ?? [],
		panels: definition.panels,
	}
}

/** The variable with `value` as its default; an empty value removes the default. */
export function withVariableValue(
	variable: DashboardVariable,
	value: string
): DashboardVariable {
	if (String(variable.default ?? "") === value) {
		return variable
	}
	const { default: _previous, ...rest } = variable
	return value === "" ? rest : { ...rest, default: value }
}

/**
 * Starts an edit session from what the viewer currently sees: the time range,
 * refresh interval, variable values and open or closed rows become the saved
 * defaults, so Save persists what was on screen.
 */
export function seedFromView(
	content: DraftContent,
	view: {
		timeRange: { from: string; to: string }
		refresh: string
		variableValues: Readonly<Record<string, string>>
		collapsedRows: ReadonlySet<string>
	}
): DraftContent {
	return {
		...content,
		time:
			view.timeRange.from === content.time.from &&
			view.timeRange.to === content.time.to
				? content.time
				: { from: view.timeRange.from, to: view.timeRange.to },
		refresh: view.refresh,
		variables: content.variables.map((variable) =>
			withVariableValue(variable, view.variableValues[variable.name] ?? "")
		),
		panels: withCollapsedRows(content.panels, view.collapsedRows),
	}
}

export function createDraft(content: DraftContent): DraftState {
	return { ...content, saved: content }
}

export function isDraftDirty({ saved, ...content }: DraftState) {
	return JSON.stringify(content) !== JSON.stringify(saved)
}

export function draftReducer(
	state: DraftState,
	action: DraftAction
): DraftState {
	switch (action.type) {
		case "reset":
			return createDraft(action.content)
		case "add": {
			const created = newPanel(action.panelType, action.eventName)
			const panel: DataPanel = {
				...created,
				id: action.id,
				grid: { x: 0, y: bottomOf(state.panels), ...created.grid },
			}
			return { ...state, panels: [...state.panels, panel] }
		}
		case "duplicate": {
			const source = state.panels.find((panel) => panel.id === action.id)
			if (!source || isRow(source)) {
				return state
			}
			const copy: DataPanel = {
				...structuredClone(source),
				id: newPanelId(),
				title: `${source.title} (copy)`,
				grid: { ...source.grid, x: 0, y: bottomOf(state.panels) },
			}
			return { ...state, panels: [...state.panels, copy] }
		}
		case "delete":
			return {
				...state,
				panels: state.panels.filter((panel) => panel.id !== action.id),
			}
		case "addRow": {
			const row: DashboardPanel = {
				id: action.id,
				title: "New row",
				type: "row",
				collapsed: false,
				grid: { x: 0, y: 0, ...rowSize },
			}
			return {
				...state,
				panels: [
					row,
					...state.panels.map((panel) => ({
						...panel,
						grid: { ...panel.grid, y: panel.grid.y + rowSize.h },
					})),
				] as DashboardPanel[],
			}
		}
		case "renameRow":
			return {
				...state,
				panels: state.panels.map((panel) =>
					panel.id === action.id && isRow(panel)
						? { ...panel, title: action.title }
						: panel
				),
			}
		case "setRowCollapsed":
			return {
				...state,
				panels: state.panels.map((panel) =>
					panel.id === action.id && isRow(panel)
						? { ...panel, collapsed: action.collapsed }
						: panel
				),
			}
		case "removeRow": {
			const removed = new Set([
				action.id,
				...(action.withPanels
					? rowMembers(state.panels, action.id).map((member) => member.id)
					: []),
			])
			return {
				...state,
				panels: state.panels.filter((panel) => !removed.has(panel.id)),
			}
		}
		case "updatePanel": {
			const panels = state.panels.map((panel) => {
				if (panel.id !== action.id || isRow(panel)) {
					return panel
				}
				const next = { ...panel, ...action.changes }
				const min = panelMinSizes[next.type]
				return {
					...next,
					grid: {
						...next.grid,
						w: Math.max(next.grid.w, min.w),
						h: Math.max(next.grid.h, min.h),
					},
				}
			})
			return { ...state, panels }
		}
		case "renameColumn":
			return {
				...state,
				panels: state.panels.map((panel) =>
					panel.id === action.id && !isRow(panel)
						? {
								...panel,
								display: withColumnLabel(
									panel.display,
									action.key,
									action.label
								),
							}
						: panel
				),
			}
		case "setName":
			return { ...state, name: action.name }
		case "setTime":
			return { ...state, time: action.time }
		case "setRefresh":
			return { ...state, refresh: action.refresh }
		case "setSharedCrosshair":
			return { ...state, sharedCrosshair: action.sharedCrosshair }
		case "setVariableValue":
			return {
				...state,
				variables: state.variables.map((variable) =>
					variable.name === action.name
						? withVariableValue(variable, action.value)
						: variable
				),
			}
		case "addVariable":
			return { ...state, variables: [...state.variables, action.variable] }
		case "updateVariable": {
			const renamed = action.variable.name !== action.name
			return {
				...state,
				variables: state.variables.map((variable) =>
					variable.name === action.name ? action.variable : variable
				),
				panels: renamed
					? renameVariableUses(state.panels, action.name, action.variable.name)
					: state.panels,
			}
		}
		case "deleteVariable":
			return {
				...state,
				variables: state.variables.filter(
					(variable) => variable.name !== action.name
				),
			}
		case "moveRow":
			return {
				...state,
				panels: moveRowBlock(state.panels, action.id, action.y),
			}
		case "move": {
			const placementById = new Map(
				action.placements.map((placement) => [placement.id, placement])
			)
			const panels = state.panels.map((panel) => {
				const placement = placementById.get(panel.id)
				if (!placement) {
					return panel
				}
				if (isRow(panel)) {
					return panel.grid.y === placement.y
						? panel
						: { ...panel, grid: { ...panel.grid, y: placement.y } }
				}
				const { x, y, w, h } = placement
				const grid = { x, y, w: Math.min(w, gridColumns - x), h }
				const unchanged =
					grid.x === panel.grid.x &&
					grid.y === panel.grid.y &&
					grid.w === panel.grid.w &&
					grid.h === panel.grid.h
				return unchanged ? panel : { ...panel, grid }
			})
			return panels.every((panel, index) => panel === state.panels[index])
				? state
				: { ...state, panels }
		}
	}
}

/** Local copy of a dashboard's editable content; nothing reaches the server until the caller saves it. */
export function useDashboardDraft(saved: DraftContent) {
	const [state, dispatch] = useReducer(draftReducer, saved, createDraft)
	const actions = useMemo(
		() => ({
			reset: (content: DraftContent) => dispatch({ type: "reset", content }),
			addPanel: (panelType: PanelType, eventName: string | undefined) => {
				const id = newPanelId()
				dispatch({ type: "add", panelType, eventName, id })
				return id
			},
			duplicatePanel: (id: string) => dispatch({ type: "duplicate", id }),
			deletePanel: (id: string) => dispatch({ type: "delete", id }),
			addRow: () => {
				const id = newRowId()
				dispatch({ type: "addRow", id })
				return id
			},
			renameRow: (id: string, title: string) =>
				dispatch({ type: "renameRow", id, title }),
			setRowCollapsed: (id: string, collapsed: boolean) =>
				dispatch({ type: "setRowCollapsed", id, collapsed }),
			removeRow: (id: string, withPanels: boolean) =>
				dispatch({ type: "removeRow", id, withPanels }),
			moveRow: (id: string, y: number) => dispatch({ type: "moveRow", id, y }),
			movePanels: (placements: GridPlacement[]) =>
				dispatch({ type: "move", placements }),
			updatePanel: (id: string, changes: PanelChanges) =>
				dispatch({ type: "updatePanel", id, changes }),
			renameColumn: (id: string, key: string, label: string) =>
				dispatch({ type: "renameColumn", id, key, label }),
			setName: (name: string) => dispatch({ type: "setName", name }),
			setTime: (time: { from: string; to: string }) =>
				dispatch({ type: "setTime", time }),
			setRefresh: (refresh: string) =>
				dispatch({ type: "setRefresh", refresh }),
			setSharedCrosshair: (sharedCrosshair: boolean) =>
				dispatch({ type: "setSharedCrosshair", sharedCrosshair }),
			setVariableValue: (name: string, value: string) =>
				dispatch({ type: "setVariableValue", name, value }),
			addVariable: (variable: DashboardVariable) =>
				dispatch({ type: "addVariable", variable }),
			updateVariable: (name: string, variable: DashboardVariable) =>
				dispatch({ type: "updateVariable", name, variable }),
			deleteVariable: (name: string) =>
				dispatch({ type: "deleteVariable", name }),
		}),
		[]
	)
	return useMemo(
		() => ({
			...actions,
			content: {
				name: state.name,
				time: state.time,
				refresh: state.refresh,
				sharedCrosshair: state.sharedCrosshair,
				variables: state.variables,
				panels: state.panels,
			},
			panels: state.panels,
			isDirty: isDraftDirty(state),
		}),
		[state, actions]
	)
}
