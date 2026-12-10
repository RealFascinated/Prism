import { keepPreviousData, queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { type DataPanel, substituteVariables } from "../dashboards"
import { singleValueKey } from "../table-data"
import { resolveTimeRange, type TimeRange } from "../time-range"
import { queryKeys } from "./keys"
import type { components } from "@/api/schema"

/** Query result data with the request round trip attached. */
export type TimedResult<T> = { data: T; durationMs: number }

/**
 * A table or pie panel runs as a table query: a single aggregation becomes one value column. A pie asks for the
 * highest values first so the server's group limit only cuts the smallest slices.
 */
function tableQueryOf(
	query: DataPanel["query"],
	highestFirst: boolean
): DataPanel["query"] {
	if (query.metrics || !query.aggregation) {
		return query
	}
	const { aggregation, property, interval: _interval, ...rest } = query
	return {
		...rest,
		...(highestFirst
			? { order_by: { by: singleValueKey, direction: "desc" as const } }
			: {}),
		metrics: [
			{
				key: singleValueKey,
				aggregation,
				...(property ? { property } : {}),
			},
		],
	}
}

export type PanelQueryInput = {
	projectId: string
	dashboardId: string
	panel: DataPanel
	variableValues: Record<string, string>
	timeRange: TimeRange
	/** The same range shifted back by its own length, for the stat change figure. */
	previous: boolean
	refetchIntervalMs: number | false
}

/**
 * One dashboard panel's query. The previous result stays as placeholder data while a
 * new range, variable or refresh key loads, so panels never fall back to a skeleton. The key holds the substituted query and the raw
 * `from`/`to` text, so server and client share the cache entry for relative ranges.
 */
export function panelQuery({
	projectId,
	dashboardId,
	panel,
	variableValues,
	timeRange,
	previous,
	refetchIntervalMs,
}: PanelQueryInput) {
	const substituted = substituteVariables(panel.query, variableValues)
	const query =
		panel.type === "table" || panel.type === "pie"
			? tableQueryOf(substituted, panel.type === "pie")
			: substituted
	return queryOptions({
		queryKey: queryKeys.panel(
			projectId,
			dashboardId,
			panel.id,
			previous ? "previous" : "current",
			query,
			timeRange.from,
			timeRange.to
		),
		placeholderData: keepPreviousData,
		refetchInterval: refetchIntervalMs,
		queryFn: async (): Promise<
			TimedResult<components["schemas"]["QueryResponse"]>
		> => {
			const resolved = resolveTimeRange(timeRange, new Date())
			if (!resolved) {
				throw new Error("Invalid time range")
			}
			const { from, to } = resolved
			const shift = previous ? to.getTime() - from.getTime() : 0
			const startedAt = performance.now()
			const data = requireData(
				await api.POST("/api/v1/projects/{projectId}/query", {
					params: { path: { projectId } },
					body: {
						...query,
						from: new Date(from.getTime() - shift).toISOString(),
						to: new Date(to.getTime() - shift).toISOString(),
					},
				})
			)
			return { data, durationMs: performance.now() - startedAt }
		},
	})
}
