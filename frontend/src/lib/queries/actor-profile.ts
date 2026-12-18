import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"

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
