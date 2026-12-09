import {
	type DashboardPanel,
	gridColumns,
	isRow,
	minSizeOf,
} from "./dashboards"

export type ReflowedPlacement = { x: number; y: number; w: number; h: number }

const stackedMinPanelHeight = 8

/** Reading order: top to bottom, then left to right; a row comes before panels on its own line. */
function inReadingOrder(panels: DashboardPanel[]) {
	return [...panels].sort(
		(a, b) =>
			a.grid.y - b.grid.y ||
			Number(isRow(b)) - Number(isRow(a)) ||
			a.grid.x - b.grid.x
	)
}

function scaledWidth(panel: DashboardPanel, columns: number) {
	if (isRow(panel) || columns === 1) {
		return columns
	}
	const scale = columns / gridColumns
	return Math.min(
		columns,
		Math.max(
			Math.ceil(minSizeOf(panel).w * scale),
			Math.ceil(panel.grid.w * scale)
		)
	)
}

/**
 * Lays the panels out again for a narrower grid instead of squeezing the
 * 24-column coordinates: widths are scaled (a row is always full width, one
 * column means full width and a minimum height), then each panel in reading
 * order takes the lowest, leftmost spot that fits, never above the panel
 * before it. Panels that sat side by side stay side by side when they fit,
 * and nothing is left floating. Display only; never saved.
 *
 * @param columns the column count to fit, 1 or more
 * @return the new x, y, w and h per panel id
 */
export function reflowLayout(
	panels: DashboardPanel[],
	columns: number
): Record<string, ReflowedPlacement> {
	const skyline = new Array<number>(columns).fill(0)
	const placements: Record<string, ReflowedPlacement> = {}
	let previousY = 0
	for (const panel of inReadingOrder(panels)) {
		const w = scaledWidth(panel, columns)
		const h =
			columns === 1 && !isRow(panel)
				? Math.max(panel.grid.h, minSizeOf(panel).h, stackedMinPanelHeight)
				: panel.grid.h
		let best = { x: 0, y: Number.POSITIVE_INFINITY }
		for (let x = 0; x + w <= columns; x++) {
			const y = Math.max(previousY, ...skyline.slice(x, x + w))
			if (y < best.y) {
				best = { x, y }
			}
		}
		skyline.fill(best.y + h, best.x, best.x + w)
		previousY = best.y
		placements[panel.id] = { ...best, w, h }
	}
	return placements
}
