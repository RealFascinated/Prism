import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"

export type MinecraftServer = components["schemas"]["MinecraftServerResponse"]

export function minecraftServersQuery(projectId: string, archived: boolean) {
	return queryOptions({
		queryKey: queryKeys.minecraftServers(projectId, archived),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/minecraft/servers", {
					params: { path: { projectId }, query: { archived } },
				})
			),
	})
}
