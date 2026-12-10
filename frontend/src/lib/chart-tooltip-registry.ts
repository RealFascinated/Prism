import {
	classifyTouchMove,
	hasScrollSettled,
	type TouchGesture,
} from "@/lib/touch-gesture"

type TooltipChart = {
	group: string
	getDom: () => HTMLElement
	dispatchAction: (
		payload: { type: "hideTip" } | { type: "showTip"; x: number; y: number }
	) => void
}

const charts = new Set<TooltipChart>()
let activeChart: TooltipChart | undefined
let lastScrollAt = Number.NEGATIVE_INFINITY
let touch: { x: number; y: number; gesture: TouchGesture } | undefined

/**
 * Whether charts must keep their tooltip hidden: while a finger is down and
 * has not moved sideways (it may turn into a page scroll, and the tooltip
 * would only flash), and briefly after the page scrolled. A tap, which shows
 * once the finger lifts, and a horizontal scrub are let through.
 */
export function isTooltipSuppressed() {
	return (
		(touch !== undefined && touch.gesture !== "scrub") || !isPageScrollSettled()
	)
}

function isPageScrollSettled() {
	return hasScrollSettled(performance.now(), lastScrollAt)
}

function hideOnScroll() {
	lastScrollAt = performance.now()
	hideAll()
}

function trackTouchStart(event: TouchEvent) {
	const point = event.touches.item(0)
	touch =
		event.touches.length === 1 && point
			? { x: point.clientX, y: point.clientY, gesture: "pending" }
			: undefined
}

function trackTouchMove(event: TouchEvent) {
	const point = event.touches.item(0)
	if (!touch || !point || touch.gesture !== "pending") {
		return
	}
	touch.gesture = classifyTouchMove(
		point.clientX - touch.x,
		point.clientY - touch.y
	)
	if (touch.gesture === "scroll") {
		hideAll()
	}
}

/**
 * Shows the tooltip of a tapped chart once the finger lifts. The touch-emulated
 * mouse move ECharts would use for this fires at the touch start, while
 * the tooltip is still suppressed, and a repeat at the same spot does not re-show it.
 */
function trackTouchEnd(event: TouchEvent) {
	const wasTap = touch?.gesture === "pending"
	touch = undefined
	const point = event.changedTouches.item(0)
	if (!wasTap || !point || !(event.target instanceof Node)) {
		return
	}
	const target = event.target
	const tapped = [...charts].find((chart) => chart.getDom().contains(target))
	if (!tapped || !isPageScrollSettled()) {
		return
	}
	const bounds = tapped.getDom().getBoundingClientRect()
	tapped.dispatchAction({
		type: "showTip",
		x: point.clientX - bounds.left,
		y: point.clientY - bounds.top,
	})
}

function hideAll() {
	activeChart = undefined
	for (const chart of charts) {
		chart.dispatchAction({ type: "hideTip" })
	}
}

function hideOnOutsideTouch(event: TouchEvent) {
	const target = event.target
	if (
		target instanceof Node &&
		[...charts].some((chart) => chart.getDom().contains(target))
	) {
		return
	}
	hideAll()
}

function listen() {
	const options = { capture: true, passive: true }
	window.addEventListener("scroll", hideOnScroll, options)
	document.addEventListener("touchstart", hideOnOutsideTouch, options)
	document.addEventListener("touchstart", trackTouchStart, options)
	document.addEventListener("touchmove", trackTouchMove, options)
	document.addEventListener("touchend", trackTouchEnd, options)
	document.addEventListener("touchcancel", trackTouchEnd, options)
}

function unlisten() {
	const options = { capture: true }
	window.removeEventListener("scroll", hideOnScroll, options)
	document.removeEventListener("touchstart", hideOnOutsideTouch, options)
	document.removeEventListener("touchstart", trackTouchStart, options)
	document.removeEventListener("touchmove", trackTouchMove, options)
	document.removeEventListener("touchend", trackTouchEnd, options)
	document.removeEventListener("touchcancel", trackTouchEnd, options)
}

/**
 * Tracks every chart with a tooltip so only one is visible at a time and all
 * of them close on page scroll or a touch outside any chart; touch devices have
 * no mouseout, so tooltips would otherwise stay stuck over other content.
 *
 * @returns a function that unregisters the chart
 */
export function registerTooltipChart(chart: TooltipChart) {
	if (charts.size === 0) {
		listen()
	}
	charts.add(chart)
	return () => {
		charts.delete(chart)
		if (activeChart === chart) {
			activeChart = undefined
		}
		if (charts.size === 0) {
			unlisten()
		}
	}
}

/**
 * Marks a chart as the one showing a tooltip and hides the previous one. Charts
 * in the same crosshair group are left alone: hiding one would hide the whole
 * group, and only the hovered member renders content anyway.
 */
export function claimTooltip(chart: TooltipChart) {
	const previous = activeChart
	activeChart = chart
	if (!previous || previous === chart || !charts.has(previous)) {
		return
	}
	if (previous.group !== "" && previous.group === chart.group) {
		return
	}
	queueMicrotask(() => previous.dispatchAction({ type: "hideTip" }))
}
