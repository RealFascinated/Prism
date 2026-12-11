import { api } from "./api"
import { toApiError } from "./api-error"
import { requireOk } from "./api-request"
import { rangeFromSearch, type TimeRange } from "./time-range"
import type { FormatId } from "./formats"
import type { Threshold } from "./thresholds"
import type { components } from "@/api/schema"
import layoutSizes from "./layout-sizes.json"

type QueryRequest = components["schemas"]["QueryRequest"]
export type DashboardSummary = components["schemas"]["DashboardSummaryResponse"]
export type DashboardResponse = components["schemas"]["DashboardResponse"]

export const panelTypes = ["timeseries", "bar", "stat", "table", "pie"] as const

export type ColumnDisplay = {
	label?: string
	format?: FormatId
	decimals?: number
	thresholds?: Threshold[]
}

export const statReductions = [
	"last",
	"first",
	"sum",
	"avg",
	"min",
	"max",
] as const

export type StatReduction = (typeof statReductions)[number]

export const defaultStatReduction: StatReduction = "last"

export const legendPositions = ["top", "bottom", "right", "hidden"] as const
export type LegendPosition = (typeof legendPositions)[number]

/** Panel types that draw a legend. */
export function hasLegend(type: string) {
	return type === "timeseries" || type === "bar" || type === "pie"
}

/** Where a legend sits when the panel does not say: charts keep it above the plot, pies below. */
export function defaultLegend(type: string): LegendPosition {
	return type === "pie" ? "bottom" : "top"
}

export const pieValueLabels = ["value", "percent", "both"] as const
export type PieValueLabel = (typeof pieValueLabels)[number]

export const defaultMaxSlices = 8
export const minMaxSlices = 2
export const maxMaxSlices = 20

export type PanelDisplay = {
	donut?: boolean
	legend?: LegendPosition
	smooth?: boolean
	show_values?: PieValueLabel
	max_slices?: number
	reduce?: StatReduction
	format?: FormatId
	decimals?: number
	columns?: Record<string, ColumnDisplay>
	thresholds?: Threshold[]
	y_axis?: { min?: number; max?: number }
	value_format?: "none" | "humanize"
	value_labels?: Record<string, string>
	series_name?: string
}

export type DataPanel = {
	id: string
	title: string
	type: (typeof panelTypes)[number]
	grid: { x: number; y: number; w: number; h: number }
	query: Omit<QueryRequest, "from" | "to">
	display?: PanelDisplay
	description?: string
}

/** A full-width section header; the data panels below it, up to the next row, belong to it. */
export type RowPanel = {
	id: string
	title: string
	type: "row"
	collapsed: boolean
	grid: { x: 0; y: number; w: 24; h: 1 }
}

export type DashboardPanel = DataPanel | RowPanel

export function isRow(panel: DashboardPanel): panel is RowPanel {
	return panel.type === "row"
}

export type DashboardVariable = {
	name: string
	label?: string
	property: string
	default?: string | number | boolean | null
}

/** The only `schema_version` the API accepts; keep in step with the backend `DashboardMigrator.CURRENT_VERSION`. */
export const DASHBOARD_SCHEMA_VERSION = 15

/** Mirrors the dashboard JSON schema served by the API. */
export type DashboardDefinition = {
	schema_version: typeof DASHBOARD_SCHEMA_VERSION
	time: { from: string; to: string }
	refresh: string
	shared_crosshair: boolean
	variables?: DashboardVariable[]
	panels: DashboardPanel[]
}

/** Matches every event; a query needs an event name or at least one filter. */
export const allEventsFilter = {
	property: "event_name",
	op: "neq",
	value: "",
} as const

/** One timeseries panel counting every event, so a new dashboard shows data right away. */
export const starterDefinition: DashboardDefinition = {
	schema_version: DASHBOARD_SCHEMA_VERSION,
	time: { from: "now-24h", to: "now" },
	refresh: "off",
	shared_crosshair: false,
	variables: [],
	panels: [
		{
			id: "events",
			title: "Events",
			type: "timeseries",
			grid: { x: 0, y: 0, w: 24, h: 8 },
			query: {
				aggregation: "count",
				filters: [allEventsFilter],
				interval: "auto",
				source: "events",
			},
			display: { format: "number" },
		},
	],
}

export type PanelType = DataPanel["type"]

export const gridColumns = 24
export const gridRowHeight = 32
export const gridGap = 16

export const panelTypeLabels: Record<PanelType, string> = {
	timeseries: "Time series",
	bar: "Bar chart",
	stat: "Stat",
	table: "Table",
	pie: "Pie chart",
}

export const rowSize = { w: 24, h: 1 } as const

const panelSizes: Record<
	PanelType,
	{ default: { w: number; h: number }; min: { w: number; h: number } }
> = layoutSizes

export const panelMinSizes = Object.fromEntries(
	panelTypes.map((type) => [type, panelSizes[type].min])
) as Record<PanelType, { w: number; h: number }>

const panelDefaultSizes = Object.fromEntries(
	panelTypes.map((type) => [type, panelSizes[type].default])
) as Record<PanelType, { w: number; h: number }>

export function newPanelId() {
	return `panel_${crypto.randomUUID().replaceAll("-", "").slice(0, 8)}`
}

export function newRowId() {
	return `row_${crypto.randomUUID().replaceAll("-", "").slice(0, 8)}`
}

/** The smallest size a panel can be dragged to; a row is always full width and one unit high. */
export function minSizeOf(panel: DashboardPanel) {
	return isRow(panel) ? rowSize : panelMinSizes[panel.type]
}

/** A starter panel for the type: counts the given event, or every event when there is none. */
export function newPanel(
	type: PanelType,
	eventName: string | undefined
): Omit<DataPanel, "grid"> & { grid: { w: number; h: number } } {
	const counting: DataPanel["query"] =
		type === "pie"
			? { metrics: [{ key: "value", aggregation: "count" }] }
			: { aggregation: "count", interval: "auto" }
	const query: DataPanel["query"] = eventName
		? { event_name: eventName, ...counting }
		: { ...counting, filters: [allEventsFilter] }
	return {
		id: newPanelId(),
		title: eventName ?? `New ${panelTypeLabels[type].toLowerCase()}`,
		type,
		grid: panelDefaultSizes[type],
		query,
	}
}

/** Starred dashboards first, each group by name. */
export function sortDashboards(dashboards: DashboardSummary[]) {
	return [...dashboards].sort(
		(a, b) =>
			Number(b.starred) - Number(a.starred) ||
			(a.name ?? "").localeCompare(b.name ?? "")
	)
}

export async function createDashboard(
	projectId: string,
	values: { name: string }
) {
	const { data, error, response } = await api.POST(
		"/api/v1/projects/{projectId}/dashboards",
		{
			params: { path: { projectId } },
			body: { ...values, definition: starterDefinition },
		}
	)
	if (!data) {
		throw toApiError(error, response)
	}
	return data
}

/** Saves the whole definition; a stale `version` fails with `version_conflict`. */
export async function saveDashboardDefinition(
	projectId: string,
	dashboardId: string,
	values: { name: string; definition: DashboardDefinition; version: number }
) {
	const { data, error, response } = await api.PUT(
		"/api/v1/projects/{projectId}/dashboards/{dashboardId}",
		{ params: { path: { projectId, dashboardId } }, body: values }
	)
	if (!data) {
		throw toApiError(error, response)
	}
	return data
}

/** Reads the current version first, so a rename never fails on a stale version. */
export async function updateDashboardDetails(
	projectId: string,
	dashboardId: string,
	values: { name: string }
) {
	const current = await api.GET(
		"/api/v1/projects/{projectId}/dashboards/{dashboardId}",
		{ params: { path: { projectId, dashboardId } } }
	)
	if (!current.data) {
		throw toApiError(current.error, current.response)
	}
	const result = await api.PUT(
		"/api/v1/projects/{projectId}/dashboards/{dashboardId}",
		{
			params: { path: { projectId, dashboardId } },
			body: {
				...values,
				definition: current.data.definition,
				version: current.data.version ?? 0,
			},
		}
	)
	requireOk(result)
}

export async function deleteDashboard(projectId: string, dashboardId: string) {
	requireOk(
		await api.DELETE("/api/v1/projects/{projectId}/dashboards/{dashboardId}", {
			params: { path: { projectId, dashboardId } },
		})
	)
}

export async function setDashboardStar(
	projectId: string,
	dashboardId: string,
	starred: boolean
) {
	const params = { params: { path: { projectId, dashboardId } } }
	requireOk(
		starred
			? await api.PUT(
					"/api/v1/projects/{projectId}/dashboards/{dashboardId}/star",
					params
				)
			: await api.DELETE(
					"/api/v1/projects/{projectId}/dashboards/{dashboardId}/star",
					params
				)
	)
}

export const refreshOptions = ["off", "10s", "30s", "1m", "5m", "15m", "1h"]

export function refreshIntervalMs(refresh: string): number | false {
	const match = /^(\d+)([smh])$/.exec(refresh)
	if (!match) {
		return false
	}
	const unitMs = { s: 1000, m: 60_000, h: 3_600_000 }[match[2] as "s"]
	return Number(match[1]) * unitMs
}

/** The value a variable has right now: the viewer's choice, else the definition's default. */
export function variableValue(
	variable: DashboardVariable,
	chosen: Partial<Record<string, string>>
): string {
	const picked = chosen[variable.name]
	if (picked !== undefined) {
		return picked
	}
	return variable.default == null ? "" : String(variable.default)
}

/**
 * Fills `${name}` filter values from the variables. A variable with no value
 * drops its filter, so "no choice" means every value. A `gt` or `lt` filter whose
 * variable is not a number drops its filter the same way.
 */
export function substituteVariables(
	query: DataPanel["query"],
	values: Partial<Record<string, string>>
): DataPanel["query"] {
	const cohort = query.cohort
	if (!query.filters && !cohort?.filters) {
		return query
	}
	return {
		...query,
		...(query.filters
			? { filters: substituteFilters(query.filters, values) }
			: {}),
		...(cohort?.filters
			? {
					cohort: {
						...cohort,
						filters: substituteFilters(cohort.filters, values),
					},
				}
			: {}),
	}
}

function substituteFilters<TFilter extends { op: string; value?: unknown }>(
	filters: TFilter[],
	values: Partial<Record<string, string>>
): TFilter[] {
	return filters.flatMap((filter) => {
		const match =
			typeof filter.value === "string"
				? /^\$\{([A-Za-z_][A-Za-z0-9_]*)\}$/.exec(filter.value)
				: null
		if (!match) {
			return [filter]
		}
		const value = values[match[1]]
		if (value === undefined || value === "") {
			return []
		}
		if (filter.op === "in") {
			return [{ ...filter, value: [value] }]
		}
		if (filter.op === "gt" || filter.op === "lt") {
			const number = Number(value)
			return Number.isFinite(number) ? [{ ...filter, value: number }] : []
		}
		return [{ ...filter, value }]
	})
}

export type DashboardViewSearch = {
	from?: string
	to?: string
	refresh?: string
	vars?: Record<string, string>
}

/** What the page shows for a dashboard and the URL: the range, refresh choice and variable values. */
export function resolveDashboardView(
	content: Pick<DashboardDefinition, "time" | "variables"> & {
		refresh?: string
	},
	search: DashboardViewSearch,
	now: Date
) {
	const timeRange: TimeRange = rangeFromSearch(search, content.time, now)
	const refresh = search.refresh ?? content.refresh ?? "off"
	const chosen = search.vars ?? {}
	const variableValues = Object.fromEntries(
		(content.variables ?? []).map((variable) => [
			variable.name,
			variableValue(variable, chosen),
		])
	)
	return { timeRange, refresh, variableValues }
}
