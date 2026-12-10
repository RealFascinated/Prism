type Size = { width: number; height: number }
type Point = { x: number; y: number }
type Rect = Point & Size

const viewportMargin = 8
const pointerGap = 14
const touchGap = 28

/**
 * Top-left corner, in viewport (client) coordinates, for a tooltip next to the
 * pointer, kept inside the visible area on both axes. `side` puts it right of
 * the pointer (flipping left when there is no room) and centred vertically;
 * `above` is for fingers and sits over the pointer, flipping below when the top
 * is out of room, so the finger never covers it.
 *
 * @param pointer pointer position in client coordinates
 * @param content measured tooltip size
 * @param viewport visible area in client coordinates (the visual viewport, so
 * pinch zoom and the mobile URL bar are accounted for)
 * @param placement where the tooltip sits relative to the pointer
 */
export function placeTooltip(
	pointer: Point,
	content: Size,
	viewport: Rect,
	placement: "side" | "above" = "side"
): Point {
	const minX = viewport.x + viewportMargin
	const maxX = viewport.x + viewport.width - content.width - viewportMargin
	const minY = viewport.y + viewportMargin
	const maxY = viewport.y + viewport.height - content.height - viewportMargin
	if (placement === "above") {
		const above = pointer.y - touchGap - content.height
		const below = pointer.y + touchGap
		return {
			x: clamp(pointer.x - content.width / 2, minX, maxX),
			y: clamp(above >= minY ? above : below, minY, maxY),
		}
	}
	const fitsRight =
		pointer.x + pointerGap + content.width <=
		viewport.x + viewport.width - viewportMargin
	const x = fitsRight
		? pointer.x + pointerGap
		: pointer.x - pointerGap - content.width
	return {
		x: clamp(x, minX, maxX),
		y: clamp(pointer.y - content.height / 2, minY, maxY),
	}
}

/** The part of the page the user can currently see, in client coordinates. */
export function getVisibleViewport(): Rect {
	const visual = window.visualViewport
	if (visual) {
		return {
			x: visual.offsetLeft,
			y: visual.offsetTop,
			width: visual.width,
			height: visual.height,
		}
	}
	return { x: 0, y: 0, width: window.innerWidth, height: window.innerHeight }
}

/**
 * Converts a client-coordinate point into the chart-local coordinates ECharts
 * expects from a tooltip `position` callback when the tooltip lives in
 * `document.body`. ECharts maps those back to the body through the chart's
 * offset-parent chain, which ignores the scroll position of inner scroll
 * containers (the dashboard scrolls inside a div), so subtracting the chart's
 * client rectangle would put the tooltip a whole scroll offset off screen.
 */
export function clientToBodyLocal(
	chartElement: HTMLElement,
	client: Point
): Point {
	let left = 0
	let top = 0
	for (
		let element: HTMLElement | null = chartElement;
		element;
		element =
			element.offsetParent instanceof HTMLElement ? element.offsetParent : null
	) {
		left += element.offsetLeft
		top += element.offsetTop
	}
	return {
		x: client.x + window.scrollX - left,
		y: client.y + window.scrollY - top,
	}
}

function clamp(value: number, min: number, max: number) {
	return Math.max(min, Math.min(value, Math.max(min, max)))
}
