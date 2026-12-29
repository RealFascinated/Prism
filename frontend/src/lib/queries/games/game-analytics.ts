import type { QueryFunctionContext } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { batchedQuery } from "@/lib/queries/query-batch"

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
 * Whether a query must not share a request, whose answers all arrive together: the first presence
 * answer, whose instant every other card of its page waits for, and samples, which take many times
 * as long as the rest.
 */
function goesAlone(request: GameAnalyticsRequest): boolean {
	return (
		request.sample !== undefined ||
		(request.presence !== undefined && request.presence.as_of === undefined)
	)
}

/**
 * Runs a page's structured query, in one request with the others the page asks for at that moment.
 *
 * @param projectId the project from the route
 * @param request the query
 * @param context what the query function was called with
 * @throws ApiError with the status and code the query fails with
 */
export async function loadGameAnalytics(
	projectId: string,
	request: GameAnalyticsRequest,
	{ client, signal }: Pick<QueryFunctionContext, "client" | "signal">
): Promise<GameAnalyticsResponse> {
	if (!goesAlone(request)) {
		return batchedQuery(client, projectId, request, signal)
	}
	return requireData(
		await api.POST("/api/v1/projects/{projectId}/query", {
			params: { path: { projectId } },
			body: request,
			signal,
		})
	)
}
