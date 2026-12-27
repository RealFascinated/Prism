import { isAdditive } from "@/lib/panels/aggregations"
import { defaultMaxSlices, type PanelDisplay } from "@/lib/dashboard/dashboards"
import { formatGroupValue } from "@/lib/panels/display"
import type { TableData } from "@/lib/panels/table-data"
import { sortTooltipRows, type TooltipRow } from "@/lib/charts/tooltip-rows"

export type PieSlice = { name: string; value: number }

const otherSliceName = "Other"

type PieData = {
	slices: PieSlice[]
	/** Groups left out of the pie: past `max_slices` for a metric that cannot be added up, or a value of zero or less. */
	hiddenRows: number
	/** The query hit its row limit, so groups beyond the fetched rows are missing. */
	truncated: boolean
	totalRows: number
}

/**
 * The slices of a pie from a grouped table: the first group column names each
 * slice and the first metric column sizes it. Slices are sorted highest first.
 * Beyond `max_slices` the rest are added into one "Other" slice only for count
 * and sum; any other metric (unique counts, averages, percentiles, shares)
 * cannot be added across groups, so those groups are reported as hidden
 * instead. Groups with a value of zero or less cannot be drawn and are counted
 * as hidden too.
 */
export function toPieData(
	data: TableData,
	display: PanelDisplay | undefined,
	aggregation: string | undefined
): PieData {
	const labelColumn = data.columns.findIndex(
		(column) => column.type === "group"
	)
	const valueColumn = data.columns.findIndex(
		(column) => column.type === "metric"
	)
	const empty = {
		slices: [],
		hiddenRows: 0,
		truncated: data.truncated,
		totalRows: data.totalRows,
	}
	if (labelColumn < 0 || valueColumn < 0) {
		return empty
	}
	let hiddenRows = 0
	const slices = data.rows
		.flatMap((row) => {
			const value = row[valueColumn]
			if (typeof value !== "number") {
				return []
			}
			if (value <= 0) {
				hiddenRows += 1
				return []
			}
			return [
				{
					name: formatGroupValue(String(row[labelColumn] ?? ""), display),
					value,
				},
			]
		})
		.sort((first, second) => second.value - first.value)
	const maxSlices = display?.max_slices ?? defaultMaxSlices
	const base = {
		hiddenRows,
		truncated: data.truncated,
		totalRows: data.totalRows,
	}
	if (slices.length <= maxSlices) {
		return { ...base, slices }
	}
	if (!isAdditive(aggregation)) {
		return {
			...base,
			hiddenRows: hiddenRows + slices.length - maxSlices,
			slices: slices.slice(0, maxSlices),
		}
	}
	const kept = slices.slice(0, maxSlices - 1)
	const other = slices
		.slice(maxSlices - 1)
		.reduce((total, slice) => total + slice.value, 0)
	return { ...base, slices: [...kept, { name: otherSliceName, value: other }] }
}

/**
 * Tooltip rows for every slice, highest value first, each with its share of the
 * total. A row's `seriesIndex` is the slice's position in `slices`, which is how
 * ECharts reports the hovered slice.
 *
 * @param slices slices in chart order
 * @param colors colour of each slice, lined up with `slices`
 */
export function pieTooltipRows(
	slices: PieSlice[],
	colors: string[]
): TooltipRow[] {
	const total = slices.reduce((sum, slice) => sum + slice.value, 0)
	return sortTooltipRows(
		slices.map((slice, index) => ({
			name: slice.name,
			color: colors[index],
			value: slice.value,
			seriesIndex: index,
			detail: `${(total > 0 ? (slice.value / total) * 100 : 0).toFixed(1)}%`,
		}))
	)
}
