import { useMemo, useRef } from "react"
import { createTimeAnchor, type TimeAnchor } from "@/lib/format/time-anchor"

/**
 * A dashboard's time anchor: `initialMs` (the time the page was loaded at) at first, and a new one at the present
 * whenever one of `viewDeps` changes, i.e. whenever the range or variables change what the panels ask for.
 */
export function useTimeAnchor(
	initialMs: number,
	viewDeps: readonly unknown[]
): TimeAnchor {
	const first = useRef(true)
	return useMemo(() => {
		const startMs = first.current ? initialMs : Date.now()
		first.current = false
		return createTimeAnchor(startMs)
	}, viewDeps)
}
