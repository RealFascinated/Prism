import type { QueryClient } from "@tanstack/react-query"
import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { requireData, requireOk } from "../api-request"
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

/**
 * The names of the proxy backends the proxy reported that no registered server is linked to.
 *
 * @param projectId the project from the route
 */
export function unlinkedProxyBackendsQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.minecraftUnlinkedProxyBackends(projectId),
		queryFn: async () =>
			requireData(
				await api.GET(
					"/api/v1/projects/{projectId}/minecraft/servers/unlinked",
					{
						params: { path: { projectId } },
					}
				)
			),
	})
}

/**
 * Archives a server or restores it. The server's revision is sent so a page that is behind cannot
 * overwrite a newer change; the server's name and history stay as they are.
 *
 * @param queryClient reloads both server lists after the change
 * @param projectId the project from the route
 * @param server the server to change, with the revision the page holds
 * @param archived true to archive, false to restore
 */
export async function setMinecraftServerArchived(
	queryClient: QueryClient,
	projectId: string,
	server: MinecraftServer,
	archived: boolean
): Promise<void> {
	const serverId = server.id ?? ""
	const body = { expected_revision: server.revision ?? 0 }
	if (archived) {
		requireOk(
			await api.POST(
				"/api/v1/projects/{projectId}/minecraft/servers/{serverId}/archive",
				{ params: { path: { projectId, serverId } }, body }
			)
		)
	} else {
		requireOk(
			await api.POST(
				"/api/v1/projects/{projectId}/minecraft/servers/{serverId}/restore",
				{ params: { path: { projectId, serverId } }, body }
			)
		)
	}
	await Promise.all([
		queryClient.invalidateQueries({
			queryKey: queryKeys.minecraftServers(projectId, false),
		}),
		queryClient.invalidateQueries({
			queryKey: queryKeys.minecraftServers(projectId, true),
		}),
	])
}
