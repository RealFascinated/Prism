import { api } from "./api"
import { requireData, requireOk } from "./api-request"
import type { Aggregation } from "./aggregations"
import type { ActorMeasure } from "./actor-measures"
import type { FormatId } from "./formats"
import type { Threshold } from "./thresholds"
import type { components } from "@/api/schema"
import layoutSizes from "./layout-sizes.json"

/**
 * The query endpoint's request with the aggregation names widened to the actor measures, which the generated schema
 * does not list. Everything else is the schema as is.
 */
type QueryRequest = Omit<
	components["schemas"]["QueryRequest"],
	"aggregation" | "metrics"
> & {
	aggregation?: Aggregation | ActorMeasure
	metrics?: (Omit<components["schemas"]["QueryMetric"], "aggregation"> & {
		aggregation: Aggregation | ActorMeasure
	})[]
}
export type DashboardSummary = components["schemas"]["DashboardSummaryResponse"]

export const panelTypes = [
	"timeseries",
	"bar",
	"stat",
	"table",
	"pie",
	"heatmap",
] as const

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

export const colorScales = [
	"blue",
	"green",
	"orange",
	"red",
	"purple",
	"gray",
] as const
export type ColorScale = (typeof colorScales)[number]

export const defaultColorScale: ColorScale = "blue"

export type PanelDisplay = {
	color_scale?: ColorScale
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
	/** Required when `property` is `actor_id`: the kind whose actor ids fill the dropdown. */
	actor_kind?: string
	default?: string | number | boolean | null
}

/** The only `schema_version` the API accepts; keep in step with the backend `DashboardMigrator.CURRENT_VERSION`. */
export const DASHBOARD_SCHEMA_VERSION = 20

/** Mirrors the dashboard JSON schema served by the API. */
export type DashboardDefinition = {
	schema_version: typeof DASHBOARD_SCHEMA_VERSION
	time: { from: string; to: string }
	refresh: string
	variables?: DashboardVariable[]
	panels: DashboardPanel[]
}

/** Matches every event; a query needs an event name or at least one filter. */
export const allEventsFilter = {
	property: "event_name",
	op: "neq",
	value: "",
} as const

/** Tells the blank all-events filter apart from one the user added, so the editor can drop it when a panel picks an event. */
export function isAllEventsFilter(
	filter: NonNullable<DataPanel["query"]["filters"]>[number]
) {
	return (
		filter.property === allEventsFilter.property &&
		filter.op === allEventsFilter.op &&
		filter.value === allEventsFilter.value
	)
}

/** One timeseries panel counting every event, so a new dashboard shows data right away. */
export const starterDefinition: DashboardDefinition = {
	schema_version: DASHBOARD_SCHEMA_VERSION,
	time: { from: "now-24h", to: "now" },
	refresh: "off",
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

/**
 * Tailwind needs the literal class, so the 64px threshold cannot come from a constant.
 * The query measures the panel body, a fixed-size container, so showing the footer never changes the measurement.
 */
export const footerVisibleClass = "[@container(min-height:64px)]:flex"

export const panelTypeLabels: Record<PanelType, string> = {
	timeseries: "Time series",
	bar: "Bar chart",
	stat: "Stat",
	table: "Table",
	pie: "Pie chart",
	heatmap: "Heatmap",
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
	return requireData(
		await api.POST("/api/v1/projects/{projectId}/dashboards", {
			params: { path: { projectId } },
			body: { ...values, definition: starterDefinition },
		})
	)
}

/** Saves the whole definition; a stale `version` fails with `version_conflict`. */
export async function saveDashboardDefinition(
	projectId: string,
	dashboardId: string,
	values: { name: string; definition: DashboardDefinition; version: number }
) {
	return requireData(
		await api.PUT("/api/v1/projects/{projectId}/dashboards/{dashboardId}", {
			params: { path: { projectId, dashboardId } },
			body: values,
		})
	)
}

/** Reads the current version first, so a rename never fails on a stale version. */
export async function updateDashboardDetails(
	projectId: string,
	dashboardId: string,
	values: { name: string }
) {
	const current = requireData(
		await api.GET("/api/v1/projects/{projectId}/dashboards/{dashboardId}", {
			params: { path: { projectId, dashboardId } },
		})
	)
	const result = await api.PUT(
		"/api/v1/projects/{projectId}/dashboards/{dashboardId}",
		{
			params: { path: { projectId, dashboardId } },
			body: {
				...values,
				definition: current.definition,
				version: current.version ?? 0,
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

const refreshOptions = ["off", "10s", "30s", "1m", "5m", "15m", "1h"]

/** Menu text for an auto-refresh interval; "off" is shown capitalised, other values as-is. */
export function refreshLabel(interval: string): string {
	return interval === "off" ? "Off" : interval
}

/** Labels for every built-in refresh option, keyed by interval, for option pickers. */
export const refreshOptionLabels: Record<string, string> = Object.fromEntries(
	refreshOptions.map((option) => [option, refreshLabel(option)])
)

/** The built-in refresh options plus the current value, which may come from a shared URL. */
export function refreshChoicesFor(current: string): string[] {
	return [...new Set([...refreshOptions, current])]
}

export function refreshIntervalMs(refresh: string): number | false {
	const match = /^(\d+)([smh])$/.exec(refresh)
	if (!match) {
		return false
	}
	const unitMs = { s: 1000, m: 60_000, h: 3_600_000 }[match[2] as "s"]
	return Number(match[1]) * unitMs
}

export type DashboardViewSearch = {
	from?: string
	to?: string
	refresh?: string
	vars?: Record<string, string>
}
