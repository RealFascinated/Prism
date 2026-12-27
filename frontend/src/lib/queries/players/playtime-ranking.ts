import { gamePlaceholder } from "@/lib/queries/games/game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import type { TimeRange } from "@/lib/format/time-range"
import { queryKeys } from "@/lib/queries/keys"
import { resolveAt } from "@/lib/queries/servers/server-analytics"
import { playerKind } from "@/lib/queries/players/players"

/** The most rows the Players page's playtime ranking shows. */
const playtimeRankingLimit = 10

/**
 * The players ranked by connected time over a range, longest first. The key holds the range, so a
 * changed range or server loads again, and the range is resolved when the request runs so a refresh
 * reads the newest data.
 *
 * @param projectId the project from the route
 * @param range the page range
 * @param serverScope the server the page is scoped to, or undefined for the whole project
 */
export function playtimeRankingQuery(
	projectId: string,
	range: TimeRange,
	serverScope: string | undefined
) {
	const request = {
		kind: playerKind,
		range,
		serverScope,
		limit: playtimeRankingLimit,
	}
	return queryOptions({
		...gamePlaceholder(projectId, serverScope),
		queryKey: queryKeys.playtimeRanking(projectId, request),
		queryFn: async ({ signal }) => {
			const { from, to } = resolveAt(range, new Date())
			return requireData(
				await api.GET("/api/v1/projects/{projectId}/actors/playtime-ranking", {
					params: {
						path: { projectId },
						query: {
							kind: request.kind,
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
