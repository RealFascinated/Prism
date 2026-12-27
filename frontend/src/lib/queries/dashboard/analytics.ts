import { keepPreviousData, queryOptions } from "@tanstack/react-query"
import {
	defaultStatReduction,
	type DataPanel,
} from "@/lib/dashboard/dashboards"
import { substituteVariables } from "@/lib/dashboard/dashboard-variables"
import { showsComparison } from "@/lib/panels/stat"
import { singleValueKey } from "@/lib/panels/table-data"
import type { TimeAnchor } from "@/lib/format/time-anchor"
import { resolveTimeRange, type TimeRange } from "@/lib/format/time-range"
import { queryKeys } from "@/lib/queries/keys"
import { batchedQuery } from "@/lib/queries/dashboard/query-batch"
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

type PanelQueryInput = {
	projectId: string
	scopeKey: string
	panel: DataPanel
	variableValues: Record<string, string>
	timeRange: TimeRange
	/** Resolves relative ranges; without one each fetch uses the time it runs at. */
	anchor?: TimeAnchor
	enabled?: boolean
}

/**
 * One dashboard panel's query, sent in a batch with the other panels asking at the same time. A stat that shows a
 * change also asks for the period before the range, which the same response carries. The previous result stays as
 * placeholder data while a new range or variable loads, so panels never fall back to a skeleton. The key holds the
 * substituted query and the raw `from`/`to` text, so server and client share the cache entry for relative ranges.
 */
export function panelQuery({
	projectId,
	scopeKey,
	panel,
	variableValues,
	timeRange,
	anchor,
	enabled = true,
}: PanelQueryInput) {
	const substituted = substituteVariables(panel.query, variableValues)
	const query =
		panel.type === "table" || summedStat(panel)
			? tableQueryOf(substituted)
			: substituted
	const body = comparable(panel, query)
		? { ...query, previous_period: true }
		: query
	return queryOptions({
		queryKey: queryKeys.panel(
			projectId,
			scopeKey,
			panel.id,
			body,
			timeRange.from,
			timeRange.to
		),
		enabled,
		placeholderData: keepPreviousData,
		queryFn: async ({ client, signal }): Promise<PanelResult> => {
			const resolved = resolveTimeRange(
				timeRange,
				new Date(anchor?.now() ?? Date.now())
			)
			if (!resolved) {
				throw new Error("Invalid time range")
			}
			const fromMs = wholeSecondsMs(resolved.from.getTime())
			const toMs = wholeSecondsMs(resolved.to.getTime())
			const data = await batchedQuery(
				client,
				projectId,
				{
					...body,
					from: new Date(fromMs).toISOString(),
					to: new Date(toMs).toISOString(),
				},
				signal
			)
			return {
				data,
				rangeStartSeconds: fromMs / 1000,
				rangeEndSeconds: toMs / 1000,
			}
		},
	})
}
