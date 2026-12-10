type Size = { width: number; height: number }
type Point = { x: number; y: number }

const viewportMargin = 8
const pointerGap = 14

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
