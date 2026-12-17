import { keepPreviousData, queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { type DataPanel } from "../dashboards"
import { substituteVariables } from "../dashboard-variables"
import { singleValueKey } from "../table-data"
import {
	panelPriority,
	panelScheduler,
	staggeredInterval,
} from "../panel-scheduler"
import { isRelative, resolveTimeRange, type TimeRange } from "../time-range"
import { queryKeys } from "./keys"
import type { components } from "@/api/schema"

/** A panel query result with the end of the requested range, epoch seconds. */
type PanelResult = {
	data: components["schemas"]["QueryResponse"]
	rangeStartSeconds: number
	rangeEndSeconds: number
}

/**
 * Whole seconds of a range bound. The API works in seconds, so a bound with milliseconds would make the
 * current and the previous period share or miss a second.
 */
function wholeSecondsMs(time: number): number {
	return Math.floor(time / 1000) * 1000
}

/** A table panel with a single aggregation runs as a table query with one value column. */
function tableQueryOf(query: DataPanel["query"]): DataPanel["query"] {
	if (query.metrics || !query.aggregation) {
		return query
	}
	const {
		aggregation,
		property,
		per,
		interval: _interval,
		min_interval: _minInterval,
		...rest
	} = query
	return {
		...rest,
		metrics: [
			{
				key: singleValueKey,
				aggregation,
				...(property ? { property } : {}),
				...(per ? { per } : {}),
			},
		],
	}
}

/**
 * A stat that adds up a count or sum asks for the whole range as one table row, so it covers exactly the
 * requested range (a series rounds both ends out to whole buckets) and the change against the previous period
 * compares two ranges that do not overlap.
 */
function summedStat(panel: DataPanel): boolean {
	return panel.type === "stat" && panel.display?.reduce === "sum"
}

/** Lets the browser run a panel's query behind the others, visible panels first; leave it out to run at once (server loaders). */
export type PanelQueueing = {
	isVisible: () => boolean | undefined
}

type PanelQueryInput = {
	projectId: string
	scopeKey: string
	panel: DataPanel
	variableValues: Record<string, string>
	timeRange: TimeRange
	/** The same range shifted back by its own length, for the stat change figure. */
	previous: boolean
	refetchIntervalMs: number | false
	queueing?: PanelQueueing
}

/**
 * One dashboard panel's query. The previous result stays as placeholder data while a
 * new range, variable or refresh key loads, so panels never fall back to a skeleton. The key holds the substituted query and the raw
 * `from`/`to` text, so server and client share the cache entry for relative ranges.
 */
export function panelQuery({
	projectId,
	scopeKey,
	panel,
	variableValues,
	timeRange,
	previous,
	refetchIntervalMs,
	queueing,
}: PanelQueryInput) {
	const substituted = substituteVariables(panel.query, variableValues)
	const query =
		panel.type === "table" || summedStat(panel)
			? tableQueryOf(substituted)
			: substituted
	const movesWithTime = isRelative(timeRange.from) || isRelative(timeRange.to)
	const fixedPreviousPeriod = previous && !movesWithTime
	const fetchPanel = async (
		signal: AbortSignal | undefined
	): Promise<PanelResult> => {
		const resolved = resolveTimeRange(timeRange, new Date())
		if (!resolved) {
			throw new Error("Invalid time range")
		}
		const fromMs = wholeSecondsMs(resolved.from.getTime())
		const toMs = wholeSecondsMs(resolved.to.getTime())
		const shift = previous ? toMs - fromMs : 0
		// The generated request type lists event and metric aggregations only; actor measure names
		// are plain strings the endpoint accepts, so the body is checked against the schema here.
		const body = {
			...query,
			from: new Date(fromMs - shift).toISOString(),
			to: new Date(toMs - shift).toISOString(),
		} as components["schemas"]["QueryRequest"]
		const data = requireData(
			await api.POST("/api/v1/projects/{projectId}/query", {
				params: { path: { projectId } },
				body,
				signal,
			})
		)
		return {
			data,
			rangeStartSeconds: (fromMs - shift) / 1000,
			rangeEndSeconds: (toMs - shift) / 1000,
		}
	}
	return queryOptions({
		queryKey: queryKeys.panel(
			projectId,
			scopeKey,
			panel.id,
			previous ? "previous" : "current",
			query,
			timeRange.from,
			timeRange.to
		),
		placeholderData: keepPreviousData,
		refetchInterval:
			refetchIntervalMs === false || fixedPreviousPeriod
				? false
				: staggeredInterval(refetchIntervalMs, panel.id),
		refetchIntervalInBackground: false,
		refetchOnWindowFocus: queueing
			? () => queueing.isVisible() !== false
			: true,
		queryFn: ({ signal }): Promise<PanelResult> =>
			queueing
				? panelScheduler.run(
						{
							signal,
							priority: () =>
								panelPriority(panel.grid, queueing.isVisible()) +
								(previous ? 50 : 0),
						},
						fetchPanel
					)
				: fetchPanel(signal),
	})
}
