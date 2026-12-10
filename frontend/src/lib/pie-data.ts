import { defaultMaxSlices, type PanelDisplay } from "./dashboards"
import { formatGroupValue } from "./display"
import type { TableData } from "./table-data"

export type PieSlice = { name: string; value: number }

export const otherSliceName = "Other"

/**
 * The slices of a pie from a grouped table: the first group column names each
 * slice and the first metric column sizes it. Rows without a positive value
 * are dropped, the rest are sorted highest first, and everything beyond
 * `max_slices` is added up into one "Other" slice.
 */
export function toPieSlices(
	data: TableData,
	display: PanelDisplay | undefined
): PieSlice[] {
	const labelColumn = data.columns.findIndex((column) => column.type === "group")
	const valueColumn = data.columns.findIndex((column) => column.type === "metric")
	if (labelColumn < 0 || valueColumn < 0) {
		return []
	}
	const slices = data.rows
		.flatMap((row) => {
			const value = row[valueColumn]
			return typeof value === "number" && value > 0
				? [{ name: formatGroupValue(String(row[labelColumn] ?? ""), display), value }]
				: []
		})
		.sort((first, second) => second.value - first.value)
	const maxSlices = display?.max_slices ?? defaultMaxSlices
	if (slices.length <= maxSlices) {
		return slices
	}
	const kept = slices.slice(0, maxSlices - 1)
	const other = slices
		.slice(maxSlices - 1)
		.reduce((total, slice) => total + slice.value, 0)
	return [...kept, { name: otherSliceName, value: other }]
}
