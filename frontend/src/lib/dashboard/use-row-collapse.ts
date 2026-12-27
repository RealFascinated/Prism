import { useCallback, useMemo, useState } from "react"
import {
	displayPanels,
	effectiveCollapsedRows,
	groupIntoSections,
} from "@/lib/dashboard/dashboard-rows"
import type { DashboardPanel } from "@/lib/dashboard/dashboards"

/**
 * The viewer's row collapse state: which rows the viewer toggled away from their saved state, the
 * rows that end up collapsed and the panels the grid shows. While editing, the saved state is shown
 * as is, so the editor sees what it will save.
 *
 * @param panels the dashboard's panels, rows included
 * @param editing whether the dashboard is being edited
 */
export function useRowCollapse(panels: DashboardPanel[], editing: boolean) {
	const [toggledRows, setToggledRows] = useState<ReadonlySet<string>>(new Set())
	const memberCounts = useMemo(
		() =>
			new Map(
				groupIntoSections(panels).rows.map((section) => [
					section.row.id,
					section.panels.length,
				])
			),
		[panels]
	)
	const collapsedRows = useMemo(
		() => effectiveCollapsedRows(panels, editing ? new Set() : toggledRows),
		[panels, editing, toggledRows]
	)
	const gridPanels = useMemo(
		() => displayPanels(panels, collapsedRows),
		[panels, collapsedRows]
	)
	const toggleRow = useCallback(
		(id: string) =>
			setToggledRows((previous) => {
				const next = new Set(previous)
				if (!next.delete(id)) {
					next.add(id)
				}
				return next
			}),
		[]
	)
	const resetToggledRows = useCallback(() => setToggledRows(new Set()), [])
	return {
		toggledRows,
		memberCounts,
		collapsedRows,
		gridPanels,
		toggleRow,
		resetToggledRows,
	}
}
