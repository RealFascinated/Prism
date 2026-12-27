import { z } from "zod"
import { refreshIntervalMs } from "@/lib/dashboard/dashboards"
import {
	rangeFromSearch,
	type TimeRange,
	timeRangeSearchSchema,
} from "@/lib/format/time-range"

/** The range a curated page shows until the URL names one. */
export const defaultGameTimeRange: TimeRange = { from: "now-30d", to: "now" }

export const defaultGameRefresh = "1m"

/**
 * The search state every curated page shares: the page range, the auto-refresh interval, the
 * server the page is scoped to and whether time charts overlay the previous period. A value that
 * does not parse is dropped, so the page falls back to its default.
 */
export const gamePageSearchSchema = timeRangeSearchSchema.extend({
	refresh: z.string().optional().catch(undefined),
	server: z.string().optional().catch(undefined),
	compare: z.boolean().optional().catch(undefined),
})

export type GamePageSearch = z.infer<typeof gamePageSearchSchema>

/**
 * The range a page queries: the URL's range when it is valid, else the default.
 *
 * @param now the epoch milliseconds the page resolved its range at
 */
export function resolveGameRange(
	search: GamePageSearch,
	now: number
): TimeRange {
	return rangeFromSearch(search, defaultGameTimeRange, new Date(now))
}

/** The auto-refresh interval the URL asks for, as the page's queries poll at it; false when off. */
export function gameRefreshIntervalMs(search: GamePageSearch): number | false {
	return refreshIntervalMs(search.refresh ?? defaultGameRefresh)
}
