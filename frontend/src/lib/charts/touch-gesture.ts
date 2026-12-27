export type TouchGesture = "pending" | "scrub" | "scroll"

/** Movement in pixels below which a touch is still undecided between a tap and a drag. */
export const touchSlop = 12

/** Tooltips stay hidden this long after the last page scroll event, so momentum scrolling stays quiet. */
export const scrollSettleMs = 150

/**
 * Classifies a touch from its movement since it started: vertical movement is
 * the page scrolling, horizontal movement is a scrub across the chart.
 */
export function classifyTouchMove(dx: number, dy: number): TouchGesture {
	if (Math.hypot(dx, dy) < touchSlop) {
		return "pending"
	}
	return Math.abs(dx) > Math.abs(dy) ? "scrub" : "scroll"
}

/** Whether enough time passed since the last scroll event for a tooltip to show. */
export function hasScrollSettled(now: number, lastScrollAt: number): boolean {
	return now - lastScrollAt >= scrollSettleMs
}
