import {
	type DashboardPanel,
	gridColumns,
	isRow,
	minSizeOf,
} from "./dashboards"

export type ReflowedPlacement = { x: number; y: number; w: number; h: number }

const stackedMinPanelHeight = 8

/** Column count of the narrowest layout: every panel is full width and stacked. */
export const stackedColumns = 1

const stackedMaxStatHeight = 5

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
	if (isRow(panel) || columns <= stackedColumns) {
		return columns
	}
	if (panel.type === "stat" && columns < gridColumns) {
		return Math.max(1, Math.floor(columns / 3))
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

function stackedHeight(panel: DashboardPanel, columns: number) {
	if (columns > stackedColumns || isRow(panel)) {
		return panel.grid.h
	}
	if (panel.type === "stat") {
		return Math.max(
			minSizeOf(panel).h,
			Math.min(panel.grid.h, stackedMaxStatHeight)
		)
	}
	return Math.max(panel.grid.h, minSizeOf(panel).h, stackedMinPanelHeight)
}

/**
 * Widens the stat panels left over on the last line of each consecutive run of
 * stat panels so they share the whole line and no cell stays empty.
 */
function widenLastStatLine(
	ordered: DashboardPanel[],
	widths: Map<string, number>,
	columns: number
) {
	let run: DashboardPanel[] = []
	const finishRun = () => {
		if (run.length > 0) {
			const perLine = Math.floor(columns / (widths.get(run[0].id) ?? columns))
			const leftover = run.length % perLine
			if (leftover > 0) {
				const widened = Math.floor(columns / leftover)
				for (const panel of run.slice(-leftover)) {
					widths.set(panel.id, widened)
				}
			}
		}
		run = []
	}
	for (const panel of ordered) {
		if (!isRow(panel) && panel.type === "stat") {
			run.push(panel)
		} else {
			finishRun()
		}
	}
	finishRun()
}

/**
 * Lays the panels out again for a narrower grid instead of squeezing the
 * 24-column coordinates: widths are scaled (a row is always full width, stat panels
 * take a third of the width, and with a single column every panel is full width, charts
 * and tables with a minimum height and stat panels compact), then each panel in reading
 * order takes the lowest, leftmost spot that fits, never above the panel
 * before it. Panels that sat side by side stay side by side when they fit,
 * and nothing is left floating. Display only; never saved.
 *
 * @param columns the column count to fit, 2 or more
 * @return the new x, y, w and h per panel id
 */
export function reflowLayout(
	panels: DashboardPanel[],
	columns: number
): Record<string, ReflowedPlacement> {
	const skyline = new Array<number>(columns).fill(0)
	const placements: Record<string, ReflowedPlacement> = {}
	const ordered = inReadingOrder(panels)
	const widths = new Map(
		ordered.map((panel) => [panel.id, scaledWidth(panel, columns)])
	)
	if (columns < gridColumns) {
		widenLastStatLine(ordered, widths, columns)
	}
	let previousY = 0
	for (const panel of ordered) {
		const w = widths.get(panel.id) ?? columns
		const h = stackedHeight(panel, columns)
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
