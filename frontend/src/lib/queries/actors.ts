import { gamePlaceholder } from "@/lib/queries/games/game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { queryKeys } from "./keys"

export type ActorKind = components["schemas"]["ActorKindResponse"]

export function actorKindsQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.actorKinds(projectId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/actor-kinds", {
					params: { path: { projectId } },
				})
			),
	})
}

export function playerSearchQuery(projectId: string, query: string) {
	return queryOptions({
		...gamePlaceholder(projectId),
		queryKey: queryKeys.playerSearch(projectId, query),
		queryFn: async ({ signal }) =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/actors/players", {
					params: { path: { projectId }, query: { query } },
					signal,
				})
			),
	})
}
