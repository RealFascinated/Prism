import { isPageScrollSettled } from "@/lib/chart-tooltip-registry"
import { classifyTouch, type TouchGesture } from "@/lib/touch-gesture"

type TouchTooltipChart = {
	dispatchAction: (
		payload: { type: "showTip"; x: number; y: number } | { type: "hideTip" }
	) => void
}

/** Whether the primary pointer is a finger; such charts drive their tooltip from classified gestures. */
export function isCoarsePointer() {
	return window.matchMedia("(pointer: coarse)").matches
}

/**
 * Shows a chart's tooltip from touch gestures instead of ECharts' own touch
 * trigger (which must be set to `triggerOn: "none"`): only on a stationary tap
 * or a horizontal scrub, never while the page scrolls.
 *
 * @param onPoint receives the touch position in chart pixels before each show
 * @returns a function that removes the listeners
 */
export function attachTouchTooltip(
	container: HTMLElement,
	chart: TouchTooltipChart,
	onPoint?: (point: { x: number; y: number }) => void
) {
	let start = undefined as { x: number; y: number; at: number } | undefined
	let verdict = "pending" as TouchGesture

	const show = (touch: Touch) => {
		if (!isPageScrollSettled()) {
			return
		}
		const bounds = container.getBoundingClientRect()
		const point = {
			x: touch.clientX - bounds.left,
			y: touch.clientY - bounds.top,
		}
		onPoint?.(point)
		chart.dispatchAction({ type: "showTip", ...point })
	}

	const onStart = (event: TouchEvent) => {
		const touch = event.touches.item(0)
		if (event.touches.length !== 1 || !touch) {
			start = undefined
			return
		}
		start = { x: touch.clientX, y: touch.clientY, at: event.timeStamp }
		verdict = "pending"
	}

	const onMove = (event: TouchEvent) => {
		const touch = event.touches.item(0)
		if (!start || !touch || verdict === "scroll") {
			return
		}
		verdict = classifyTouch({
			dx: touch.clientX - start.x,
			dy: touch.clientY - start.y,
			durationMs: event.timeStamp - start.at,
			ended: false,
		})
		if (verdict === "scroll") {
			chart.dispatchAction({ type: "hideTip" })
		} else if (verdict === "scrub") {
			show(touch)
		}
	}

	const onEnd = (event: TouchEvent) => {
		const touch = event.changedTouches.item(0)
		if (start && touch && verdict === "pending") {
			const result = classifyTouch({
				dx: touch.clientX - start.x,
				dy: touch.clientY - start.y,
				durationMs: event.timeStamp - start.at,
				ended: true,
			})
			if (result === "tap") {
				show(touch)
			}
		}
		start = undefined
	}

	const onCancel = () => {
		start = undefined
		chart.dispatchAction({ type: "hideTip" })
	}

	const options = { passive: true }
	container.addEventListener("touchstart", onStart, options)
	container.addEventListener("touchmove", onMove, options)
	container.addEventListener("touchend", onEnd, options)
	container.addEventListener("touchcancel", onCancel, options)
	return () => {
		container.removeEventListener("touchstart", onStart)
		container.removeEventListener("touchmove", onMove)
		container.removeEventListener("touchend", onEnd)
		container.removeEventListener("touchcancel", onCancel)
	}
}
