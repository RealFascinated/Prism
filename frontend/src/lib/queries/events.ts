import { queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"

/** Event names that start with `prefix`, most useful first as the server orders them. */
export function eventNamesQuery(projectId: string, prefix = "") {
	return queryOptions({
		queryKey: queryKeys.eventNames(projectId, prefix),
		staleTime: 30_000,
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/event-names", {
					params: {
						path: { projectId },
						query: { prefix: prefix || undefined, limit: 50 },
					},
				})
			),
	})
}
