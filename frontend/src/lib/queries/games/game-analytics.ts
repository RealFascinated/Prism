import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"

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
