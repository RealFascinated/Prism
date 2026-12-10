type Size = { width: number; height: number }
type Point = { x: number; y: number }

const rowHeight = 22
/** Header, total row and padding around the series rows. */
const chromeHeight = 72
const minRows = 3
/** Share of the viewport height a tooltip may fill. */
const viewportShare = 0.9
const viewportMargin = 8
const pointerGap = 14

/** How many series rows fit in a tooltip without it growing taller than the viewport. */
export function tooltipRowLimit(viewportHeight: number): number {
	const available = viewportHeight * viewportShare - chromeHeight
	return Math.max(minRows, Math.floor(available / rowHeight))
}

/** Splits `rows` (already sorted) into the ones shown and how many are left out. */
export function capTooltipRows<T>(
	rows: T[],
	limit: number
): { shown: T[]; hidden: number } {
	return rows.length <= limit
		? { shown: rows, hidden: 0 }
		: { shown: rows.slice(0, limit), hidden: rows.length - limit }
}

/**
 * Top-left corner, in viewport coordinates, for a tooltip next to the pointer:
 * right of it, flipped to the left when there is no room, and kept inside the
 * viewport on both axes.
 */
export function placeTooltip(
	pointer: Point,
	content: Size,
	viewport: Size
): Point {
	const fitsRight =
		pointer.x + pointerGap + content.width <= viewport.width - viewportMargin
	const x = fitsRight
		? pointer.x + pointerGap
		: pointer.x - pointerGap - content.width
	const centeredY = pointer.y - content.height / 2
	return {
		x: clamp(
			x,
			viewportMargin,
			viewport.width - content.width - viewportMargin
		),
		y: clamp(
			centeredY,
			viewportMargin,
			viewport.height - content.height - viewportMargin
		),
	}
}

function clamp(value: number, min: number, max: number) {
	return Math.max(min, Math.min(value, Math.max(min, max)))
}
