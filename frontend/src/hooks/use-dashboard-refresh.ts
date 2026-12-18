import { useQueryClient } from "@tanstack/react-query"
import { useCallback, useEffect } from "react"
import type { TimeAnchor } from "@/lib/time-anchor"

/**
 * Refreshes a dashboard as a whole: the anchor moves to the present, then every panel that is on screen refetches in
 * one batch. Panels off screen are only marked stale and refetch when they come near the viewport. While `intervalMs`
 * is set the refresh repeats, except in a background tab, where it waits for the tab to come back.
 *
 * @returns the manual refresh
 */
export function useDashboardRefresh(
	panelsKey: readonly unknown[],
	intervalMs: number | false,
	anchor: TimeAnchor
) {
	const queryClient = useQueryClient()
	const refresh = useCallback(() => {
		anchor.advance()
		void queryClient.invalidateQueries({ queryKey: panelsKey })
	}, [anchor, queryClient, panelsKey])

	useEffect(() => {
		if (intervalMs === false) {
			return
		}
		const timer = setInterval(() => {
			if (document.visibilityState === "visible") {
				refresh()
			}
		}, intervalMs)
		return () => clearInterval(timer)
	}, [intervalMs, refresh])

	return refresh
}
