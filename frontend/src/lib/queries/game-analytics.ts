import { gamePlaceholder } from "./game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"

/**
 * A structured query over one range. The range is `from` and `to` as ISO-8601 instants; every
 * other field is the query model the dashboards and MCP use, including the actor source's
 * `actor_kind`, `stream`, `horizon_days` and `metrics`.
 */
export type GameAnalyticsRequest = components["schemas"]["QueryRequest"] & {
	from: string
	to: string
}

export type GameAnalyticsResponse = components["schemas"]["QueryResponse"]

/**
 * Runs a structured query for a project. The project comes from the route, never the request
 * body, and the signal lets a navigation cancel a request nobody is waiting for.
 *
 * @param client the API client; a parameter so tests can answer requests without a backend
 */
export async function fetchGameAnalytics(
	projectId: string,
	request: GameAnalyticsRequest,
	signal?: AbortSignal,
	client: Pick<typeof api, "POST"> = api
): Promise<GameAnalyticsResponse> {
	return requireData(
		await client.POST("/api/v1/projects/{projectId}/query", {
			params: { path: { projectId } },
			body: request,
			signal,
		})
	)
}

/**
 * The query for one request. The key holds the project and the whole request, so one project's
 * results never serve another and a changed range, filter, stream, kind, horizon or measure
 * loads again.
 *
 * @param projectId the project from the route
 * @param request the structured query, including its range
 */
export function gameAnalyticsQuery(
	projectId: string,
	request: GameAnalyticsRequest
) {
	return queryOptions({
		...gamePlaceholder(
			projectId,
			request.source,
			request.server_scope,
			request.filters
		),
		queryKey: queryKeys.gameAnalytics(projectId, request),
		queryFn: ({ signal }) => fetchGameAnalytics(projectId, request, signal),
	})
}
