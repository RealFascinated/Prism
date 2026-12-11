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
 * New margin that moves a tooltip from where it was actually drawn onto the
 * wanted corner. ECharts maps the position callback's chart-local result to the
 * tooltip container through marker rectangles, which comes out wrong in some
 * scroll and viewport setups, so the result is checked against the drawn box.
 *
 * @param margin the margin currently applied to the tooltip element
 * @param drawn top-left corner of the tooltip as drawn, in client coordinates
 * @param wanted the corner the tooltip should have, in client coordinates
 */
export function correctedMargin(margin: Point, drawn: Point, wanted: Point) {
	return {
		x: margin.x + wanted.x - drawn.x,
		y: margin.y + wanted.y - drawn.y,
	}
}

/**
 * Moves a tooltip element onto `wanted` (client coordinates) once ECharts has
 * placed it; call it right after the position callback returns.
 */
export function pinTooltipToClient(element: HTMLElement, wanted: Point) {
	queueMicrotask(() => {
		const drawn = element.getBoundingClientRect()
		if (drawn.width === 0) {
			return
		}
		const margin = correctedMargin(
			{
				x: Number.parseFloat(element.style.marginLeft) || 0,
				y: Number.parseFloat(element.style.marginTop) || 0,
			},
			{ x: drawn.left, y: drawn.top },
			wanted
		)
		element.style.marginLeft = `${margin.x}px`
		element.style.marginTop = `${margin.y}px`
	})
}

function clamp(value: number, min: number, max: number) {
	return Math.max(min, Math.min(value, Math.max(min, max)))
}

let coarsePointerQuery: MediaQueryList | undefined

/** Live: whether the primary pointer is a finger, so tooltips sit above it and may scroll. */
export function isCoarsePointer() {
	coarsePointerQuery ??= window.matchMedia("(pointer: coarse)")
	return coarsePointerQuery.matches
}

/**
 * ECharts tooltip options that put the tooltip next to the pointer, outside the
 * chart's clipping, and let a finger scroll a long list. A mouse cannot enter
 * the tooltip, so it never traps the pointer.
 */
export function pointerTooltipOptions(chart: { getDom: () => HTMLElement }) {
	return {
		enterable: isCoarsePointer(),
		appendTo: () => document.body,
		transitionDuration: 0,
		position: (
			point: [number, number],
			_params: unknown,
			element: HTMLElement,
			_rect: unknown,
			size: { contentSize: [number, number] }
		) => {
			const bounds = chart.getDom().getBoundingClientRect()
			const placed = placeTooltip(
				{ x: bounds.left + point[0], y: bounds.top + point[1] },
				{ width: size.contentSize[0], height: size.contentSize[1] },
				getVisibleViewport(),
				isCoarsePointer() ? "above" : "side"
			)
			pinTooltipToClient(element, placed)
			return [placed.x - bounds.left, placed.y - bounds.top]
		},
	}
}
