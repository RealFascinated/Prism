import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"

export type ActorProfile = components["schemas"]["ActorProfileResponse"]

/**
 * The trait profile of one actor as of a time, or as of now when `at` is omitted. The traits are untrusted text sent
 * by the game client, so render them as plain text only.
 */
export function actorProfileQuery(
	projectId: string,
	kind: string,
	id: string,
	at?: string
) {
	return queryOptions({
		queryKey: queryKeys.actorProfile(projectId, kind, id, at),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/actors/profile", {
					params: { path: { projectId }, query: { kind, id, at } },
				})
			),
	})
}
