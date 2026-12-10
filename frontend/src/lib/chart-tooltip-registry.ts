import { hasScrollSettled } from "@/lib/touch-gesture"

type TooltipChart = {
	group: string
	getDom: () => HTMLElement
	dispatchAction: (payload: { type: "hideTip" }) => void
}

const charts = new Set<TooltipChart>()
let activeChart: TooltipChart | undefined
let lastScrollAt = Number.NEGATIVE_INFINITY

/** Whether the page has stopped scrolling long enough for a tooltip to show. */
export function isPageScrollSettled() {
	return hasScrollSettled(performance.now(), lastScrollAt)
}

function hideOnScroll() {
	lastScrollAt = performance.now()
	hideAll()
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
	window.addEventListener("scroll", hideOnScroll, {
		capture: true,
		passive: true,
	})
	document.addEventListener("touchstart", hideOnOutsideTouch, {
		capture: true,
		passive: true,
	})
}

function unlisten() {
	window.removeEventListener("scroll", hideOnScroll, { capture: true })
	document.removeEventListener("touchstart", hideOnOutsideTouch, {
		capture: true,
	})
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
