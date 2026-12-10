export type TouchGesture = "pending" | "tap" | "scrub" | "scroll"

/** Movement in pixels below which a touch still counts as stationary. */
export const touchSlop = 8

/** A touch held longer than this is not a tap. */
export const tapMaxDurationMs = 500

/** Shows are ignored this long after the last page scroll event, so momentum scrolling stays quiet. */
export const scrollSettleMs = 150

/**
 * Classifies a touch from its movement since it started. Vertical movement is
 * the page scrolling, horizontal movement is a scrub across the chart, and a
 * touch that ended without moving far or lingering is a tap. A touch that is
 * still down and has not moved past the slop stays pending.
 *
 * @param ended whether the finger has been lifted
 */
export function classifyTouch(input: {
	dx: number
	dy: number
	durationMs: number
	ended: boolean
}): TouchGesture {
	const { dx, dy, durationMs, ended } = input
	if (Math.hypot(dx, dy) < touchSlop) {
		return ended && durationMs <= tapMaxDurationMs ? "tap" : "pending"
	}
	return Math.abs(dx) > Math.abs(dy) ? "scrub" : "scroll"
}

/** Whether enough time passed since the last scroll event for a tooltip to show. */
export function hasScrollSettled(now: number, lastScrollAt: number): boolean {
	return now - lastScrollAt >= scrollSettleMs
}
