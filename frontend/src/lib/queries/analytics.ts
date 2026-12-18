import { keepPreviousData, queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { type DataPanel } from "../dashboards"
import { substituteVariables } from "../dashboard-variables"
import { defaultStatReduction } from "../dashboards"
import { showsComparison } from "../stat"
import { singleValueKey } from "../table-data"
import {
	panelPriority,
	panelScheduler,
	staggeredInterval,
} from "../panel-scheduler"
import { resolveTimeRange, type TimeRange } from "../time-range"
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

/**
 * Whether the server can answer this stat's previous period in the same request: not for groups, a cohort, the actors
 * source, a share of the cohort or a metrics table, which have no previous period to read.
 */
function comparable(panel: DataPanel, query: DataPanel["query"]): boolean {
	if (
		panel.type !== "stat" ||
		!showsComparison(panel.display?.reduce ?? defaultStatReduction)
	) {
		return false
	}
	const metricsTable =
		query.source === "metrics" && query.metrics !== undefined && !query.interval
	return (
		!metricsTable &&
		query.source !== "actors" &&
		!query.group_by?.length &&
		!query.cohort &&
		!query.metrics?.some((metric) => metric.aggregation === "share_of_cohort")
	)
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
	refetchIntervalMs: number | false
	queueing?: PanelQueueing
}

/**
 * One dashboard panel's query. A stat that shows a change also asks for the period before the range, which the same
 * response carries. The previous result stays as placeholder data while a
 * new range, variable or refresh key loads, so panels never fall back to a skeleton. The key holds the substituted query and the raw
 * `from`/`to` text, so server and client share the cache entry for relative ranges.
 */
export function panelQuery({
	projectId,
	scopeKey,
	panel,
	variableValues,
	timeRange,
	refetchIntervalMs,
	queueing,
}: PanelQueryInput) {
	const substituted = substituteVariables(panel.query, variableValues)
	const query =
		panel.type === "table" || summedStat(panel)
			? tableQueryOf(substituted)
			: substituted
	const body = comparable(panel, query)
		? { ...query, previous_period: true }
		: query
	const fetchPanel = async (
		signal: AbortSignal | undefined
	): Promise<PanelResult> => {
		const resolved = resolveTimeRange(timeRange, new Date())
		if (!resolved) {
			throw new Error("Invalid time range")
		}
		const fromMs = wholeSecondsMs(resolved.from.getTime())
		const toMs = wholeSecondsMs(resolved.to.getTime())
		const data = requireData(
			await api.POST("/api/v1/projects/{projectId}/query", {
				params: { path: { projectId } },
				body: {
					...body,
					from: new Date(fromMs).toISOString(),
					to: new Date(toMs).toISOString(),
				},
				signal,
			})
		)
		return {
			data,
			rangeStartSeconds: fromMs / 1000,
			rangeEndSeconds: toMs / 1000,
		}
	}
	return queryOptions({
		queryKey: queryKeys.panel(
			projectId,
			scopeKey,
			panel.id,
			body,
			timeRange.from,
			timeRange.to
		),
		placeholderData: keepPreviousData,
		refetchInterval:
			refetchIntervalMs === false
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
							priority: () => panelPriority(panel.grid, queueing.isVisible()),
						},
						fetchPanel
					)
				: fetchPanel(signal),
	})
}
