import { type Layout, verticalCompactor } from "react-grid-layout/core"
import { type DashboardPanel, gridColumns } from "./dashboards"
import { reflowLayout, stackedColumns } from "./dashboard-responsive"
import { type RowGuideSpan, rowGuideSpans } from "./dashboard-rows"

export const mediumColumns = gridColumns / 2

/** A plain 1px line under the header's chevron; the panels are indented to its right by the grid's side padding (1.25rem, also `.dashboard-grid` in styles.css). */
export const guideLineClass = "absolute inset-y-0 w-px bg-border"

export type GridPlacements = Record<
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
 * Where every panel sits on the 24, 12 and 1 column layouts, and the vertical guide
 * line of each open row on each of them. Imports only the layout maths of
 * react-grid-layout, so viewing never loads the drag and resize components.
 */
export function gridAreas(panels: DashboardPanel[]) {
	const wide = compactedLayout(
		panels.map((panel) => ({ i: panel.id, ...panel.grid })),
		gridColumns
	)
	const medium = reflowLayout(panels, mediumColumns)
	const stacked = reflowLayout(panels, stackedColumns)
	const guides: Record<"wide" | "medium" | "stacked", RowGuideSpan[]> = {
		wide: rowGuideSpans(panels, (id) => wide[id]),
		medium: rowGuideSpans(panels, (id) => medium[id]),
		stacked: rowGuideSpans(panels, (id) => stacked[id]),
	}
	return { wide, medium, stacked, guides }
}
