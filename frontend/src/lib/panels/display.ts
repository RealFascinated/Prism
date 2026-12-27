import {
	defaultColorScale,
	defaultMaxSlices,
	defaultStatReduction,
	type PanelDisplay,
} from "@/lib/dashboard/dashboards"
import {
	dimensionLabelText,
	resolveDimensionLabel,
} from "@/lib/panels/dimension-labels"
import { type FormatId, formatValue } from "@/lib/format/formats"

export function humanize(text: string) {
	const spaced = text.replace(/[_.-]+/g, " ").trim()
	return spaced.charAt(0).toUpperCase() + spaced.slice(1)
}

/** What a group shows as when its value is empty: the events have no such property. */
const missingGroupLabel = "(none)"

/**
 * A raw group value as shown: a chosen label wins, then the registered label of its dimension, then the value format.
 * An empty value reads "(none)".
 *
 * @param raw the group value as stored (a UUID for registered dimensions)
 * @param display the panel display holding the chosen labels
 * @param dimensionKey the group field the value belongs to; omitted when the value has no dimension
 */
export function formatGroupValue(
	raw: string,
	display: PanelDisplay | undefined,
	dimensionKey?: string
) {
	const label = display?.value_labels?.[raw]
	if (label !== undefined) {
		return label
	}
	const dimensionLabel =
		dimensionKey === undefined
			? undefined
			: resolveDimensionLabel(dimensionKey, raw)
	if (dimensionLabel !== undefined) {
		return dimensionLabelText(dimensionLabel)
	}
	if (raw === "") {
		return missingGroupLabel
	}
	return display?.value_format === "humanize" ? humanize(raw) : raw
}

export const defaultSeriesName = "All events"

/**
 * Series name of a chart: its group values as shown, else the panel's display name, else `fallback`
 * (the metric name for metric panels), else "All events". A multi-aggregation series (`metricKey` set) is named by
 * the key's column label alone, or after the group values as `<groups>, <label>`; the panel's display name
 * does not apply.
 */
export function seriesName(
	group: Record<string, string> | undefined,
	display: PanelDisplay | undefined,
	fallback: string = defaultSeriesName,
	metricKey?: string
) {
	const values = Object.entries(group ?? {}).map(([key, value]) =>
		formatGroupValue(value, display, key)
	)
	if (metricKey !== undefined) {
		return [...values, columnLabel(metricKey, display)].join(", ")
	}
	if (values.length > 0) {
		return values.join(", ")
	}
	return display?.series_name ?? fallback
}

export function columnLabel(key: string, display: PanelDisplay | undefined) {
	return display?.columns?.[key]?.label ?? key
}

export type ValueFormat = { id: FormatId; decimals?: number }

/** The format of a table column: its own, else the panel's, else plain numbers. */
export function columnFormat(
	display: PanelDisplay | undefined,
	key: string
): ValueFormat {
	const column = display?.columns?.[key]
	return {
		id: column?.format ?? display?.format ?? "number",
		decimals: column?.decimals ?? display?.decimals,
	}
}

/** The panel-level format used by stat values and chart tooltips. */
export function panelFormat(display: PanelDisplay | undefined): ValueFormat {
	return { id: display?.format ?? "number", decimals: display?.decimals }
}

/** A metric value in the given format; a missing value shows a dash. */
export function formatMetricValue(
	value: number | null,
	format: ValueFormat,
	locale: string
) {
	if (value === null) {
		return "–"
	}
	return formatValue(value, format.id, format.decimals, locale)
}

/** The display with one column's label set; an empty label removes it and anything left empty. */
export function withColumnLabel(
	display: PanelDisplay | undefined,
	key: string,
	label: string
): PanelDisplay | undefined {
	const { label: _removed, ...rest } = display?.columns?.[key] ?? {}
	const column = label === "" ? rest : { ...rest, label }
	const { [key]: _column, ...otherColumns } = display?.columns ?? {}
	const columns =
		Object.keys(column).length > 0
			? { ...otherColumns, [key]: column }
			: otherColumns
	return pruneDisplay({ ...display, columns })
}

/** Drops empty parts so a display with nothing in it is no display. */
export function pruneDisplay(display: PanelDisplay): PanelDisplay | undefined {
	const pruned: PanelDisplay = {}
	if (display.columns && Object.keys(display.columns).length > 0) {
		pruned.columns = display.columns
	}
	if (display.format) {
		pruned.format = display.format
	}
	if (display.decimals !== undefined) {
		pruned.decimals = display.decimals
	}
	if (display.reduce && display.reduce !== defaultStatReduction) {
		pruned.reduce = display.reduce
	}
	if (display.thresholds && display.thresholds.length > 0) {
		pruned.thresholds = display.thresholds
	}
	if (display.y_axis && Object.keys(display.y_axis).length > 0) {
		pruned.y_axis = display.y_axis
	}
	if (display.value_format && display.value_format !== "none") {
		pruned.value_format = display.value_format
	}
	if (display.value_labels && Object.keys(display.value_labels).length > 0) {
		pruned.value_labels = display.value_labels
	}
	if (display.series_name) {
		pruned.series_name = display.series_name
	}
	if (display.color_scale && display.color_scale !== defaultColorScale) {
		pruned.color_scale = display.color_scale
	}
	if (display.donut === false) {
		pruned.donut = false
	}
	if (display.legend) {
		pruned.legend = display.legend
	}
	if (display.smooth) {
		pruned.smooth = true
	}
	if (display.show_values) {
		pruned.show_values = display.show_values
	}
	if (
		display.max_slices !== undefined &&
		display.max_slices !== defaultMaxSlices
	) {
		pruned.max_slices = display.max_slices
	}
	return Object.keys(pruned).length > 0 ? pruned : undefined
}
