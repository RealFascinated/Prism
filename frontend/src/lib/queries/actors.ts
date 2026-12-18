import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { requireData } from "../api-request"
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
