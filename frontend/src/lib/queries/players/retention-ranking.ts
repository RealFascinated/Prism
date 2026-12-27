import { gamePlaceholder } from "@/lib/queries/games/game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import type { TimeRange } from "@/lib/format/time-range"
import { queryKeys } from "@/lib/queries/keys"
import { playerKind } from "@/lib/queries/players/players"
import { resolveAt } from "@/lib/queries/servers/server-analytics"

export type RetentionRankingRow = components["schemas"]["RetentionRankingRow"]

/** The most rows the Day 7 return ranking shows. */
const retentionRankingLimit = 10

/**
 * The acquisition groups ranked by day 7 return over a range, highest return rate first. The
 * server applies the limit and ranking rules; the key holds the range, server and dimension, so
 * a changed query loads again and the range is resolved when the request runs.
 *
 * @param projectId the project from the route
 * @param range the page range
 * @param serverScope the server the page is scoped to, or undefined for the whole project
 * @param acquisitionDimension the first-touch dimension to rank by
 */
export function retentionRankingQuery(
	projectId: string,
	range: TimeRange,
	serverScope: string | undefined,
	acquisitionDimension: "country" | "join_host"
) {
	const request = {
		kind: playerKind,
		acquisitionDimension,
		range,
		serverScope,
		limit: retentionRankingLimit,
	}
	return queryOptions({
		...gamePlaceholder(projectId, serverScope, acquisitionDimension),
		queryKey: queryKeys.retentionRanking(projectId, request),
		queryFn: async ({ signal }) => {
			const { from, to } = resolveAt(range, new Date())
			return requireData(
				await api.GET("/api/v1/projects/{projectId}/actors/retention-ranking", {
					params: {
						path: { projectId },
						query: {
							kind: request.kind,
							acquisition_dimension: request.acquisitionDimension,
							from: from.toISOString(),
							to: to.toISOString(),
							server_scope: serverScope,
							limit: request.limit,
						},
					},
					signal,
				})
			)
		},
	})
}
