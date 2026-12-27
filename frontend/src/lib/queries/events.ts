import { queryOptions } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { queryKeys } from "./keys"

/** How far back the recent event count looks. */
const recentEventWindowMs = 24 * 60 * 60 * 1000

/** Event names that start with `prefix`, most useful first as the server orders them. */
export function eventNamesQuery(projectId: string, prefix = "") {
	return queryOptions({
		queryKey: queryKeys.eventNames(projectId, prefix),
		staleTime: 30_000,
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/event-names", {
					params: {
						path: { projectId },
						query: { prefix: prefix || undefined, limit: 50 },
					},
				})
			),
	})
}

/**
 * How many events of any name the project received with a timestamp in the last 24 hours. Event
 * names only list a new event after the next registry scan, minutes later; this count is live.
 */
export function recentEventCountQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.recentEventCount(projectId),
		staleTime: 5_000,
		queryFn: async ({ signal }) => {
			const now = Date.now()
			const { rows } = requireData(
				await api.POST("/api/v1/projects/{projectId}/query", {
					params: { path: { projectId } },
					body: {
						filters: [{ property: "event_name", op: "neq", value: "" }],
						metrics: [{ key: "events", aggregation: "count" }],
						from: new Date(now - recentEventWindowMs).toISOString(),
						to: new Date(now).toISOString(),
					},
					signal,
				})
			)
			return Number(rows?.[0]?.[0] ?? 0)
		},
	})
}
