import type { TimeRange } from "@/lib/format/time-range"
import { resolveAt } from "@/lib/queries/servers/server-analytics"
import { gamePlaceholder } from "@/lib/queries/games/game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { queryKeys } from "@/lib/queries/keys"

export type ActorProfile = components["schemas"]["ActorProfileResponse"]

/**
 * The latest trait snapshot of one actor with its session activity. The traits are untrusted text sent by the
 * client, so render them as plain text only.
 */
export function actorProfileQuery(projectId: string, kind: string, id: string) {
	return queryOptions({
		queryKey: queryKeys.actorProfile(projectId, kind, id),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/actors/profile", {
					params: { path: { projectId }, query: { kind, id } },
				})
			),
	})
}

export type PlayerActivity = components["schemas"]["PlayerActivityResponse"]
export type PlayerVisit = components["schemas"]["PlayerVisit"]

export function playerActivityQuery(
	projectId: string,
	playerId: string,
	range: TimeRange
) {
	return queryOptions({
		...gamePlaceholder(projectId, playerId),
		queryKey: queryKeys.playerActivity(projectId, playerId, range),
		queryFn: async ({ signal }) => {
			const { from, to } = resolveAt(range, new Date())
			return requireData(
				await api.GET(
					"/api/v1/projects/{projectId}/actors/players/{playerId}/activity",
					{
						params: {
							path: { projectId, playerId },
							query: { from: from.toISOString(), to: to.toISOString() },
						},
						signal,
					}
				)
			)
		},
	})
}
