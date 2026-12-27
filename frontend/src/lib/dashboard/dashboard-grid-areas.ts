import { type Layout, verticalCompactor } from "react-grid-layout/core"
import { type DashboardPanel, gridColumns } from "@/lib/dashboard/dashboards"
import {
	reflowLayout,
	stackedColumns,
} from "@/lib/dashboard/dashboard-responsive"

export const mediumColumns = gridColumns / 2

type GridPlacements = Record<
	string,
	{ x: number; y: number; w: number; h: number }
>

function compactedLayout(layout: Layout, columns: number): GridPlacements {
	return Object.fromEntries(
		verticalCompactor
			.compact(layout, columns)
			.map((item) => [item.i, item] as const)
	)
}

/**
 * Where every panel sits on the 24, 12 and 1 column layouts. Imports only the layout maths of
 * react-grid-layout, so viewing never loads the drag and resize components.
 */
export function gridAreas(panels: DashboardPanel[]) {
	const wide = compactedLayout(
		panels.map((panel) => ({ i: panel.id, ...panel.grid })),
		gridColumns
	)
	const medium = reflowLayout(panels, mediumColumns)
	const stacked = reflowLayout(panels, stackedColumns)
	return { wide, medium, stacked }
}
