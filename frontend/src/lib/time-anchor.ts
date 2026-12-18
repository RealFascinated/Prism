/**
 * The instant a dashboard resolves its relative ranges (`now-7d`) against. Every panel reads the same one, so panels
 * that load early and late, or after scrolling, show the same range until the dashboard refreshes.
 */
export type TimeAnchor = {
	now: () => number
	/** Moves the anchor to the present; call it when the dashboard refreshes, before its panels refetch. */
	advance: () => void
}

export function createTimeAnchor(startMs: number): TimeAnchor {
	let nowMs = startMs
	return {
		now: () => nowMs,
		advance: () => {
			nowMs = Date.now()
		},
	}
}
