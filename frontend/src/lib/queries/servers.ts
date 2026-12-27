import type { QueryClient } from "@tanstack/react-query"
import { queryOptions, useQuery } from "@tanstack/react-query"
import { useMemo } from "react"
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
 * The project's servers with active and archived merged into one list. Both queries are returned
 * too, for pages that show loading or error state or refetch both lists.
 *
 * @param projectId the project from the route
 */
export function useMinecraftServers(projectId: string) {
	const active = useQuery(minecraftServersQuery(projectId, false))
	const archived = useQuery(minecraftServersQuery(projectId, true))
	const servers = useMemo(
		() => [...(active.data ?? []), ...(archived.data ?? [])],
		[active.data, archived.data]
	)
	return { servers, active, archived }
}

/**
 * Loads the active and archived server lists and returns them merged, for route loaders that
 * need the whole list before the page renders.
 *
 * @param queryClient the cache both lists are loaded into
 * @param projectId the project from the route
 */
export async function ensureAllMinecraftServers(
	queryClient: QueryClient,
	projectId: string
): Promise<MinecraftServer[]> {
	const [active, archived] = await Promise.all([
		queryClient.ensureQueryData(minecraftServersQuery(projectId, false)),
		queryClient.ensureQueryData(minecraftServersQuery(projectId, true)),
	])
	return [...active, ...archived]
}

/**
 * Refreshes the active and archived server lists, which an archive, a restore or a deletion changes.
 */
export function invalidateServerLists(
	queryClient: QueryClient,
	projectId: string
): Promise<void> {
	return queryClient.invalidateQueries({
		queryKey: queryKeys.minecraftServerLists(projectId),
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
	const serverId = server.id
	const body = { expected_revision: server.revision }
	try {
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
	} finally {
		// A failed request, such as a stale revision, still reloads the lists so the dialog gets the new revision.
		await invalidateServerLists(queryClient, projectId)
	}
}

/**
 * Places the listed servers into the slots the listed servers already hold, in the listed order,
 * so unlisted servers keep their place in the list.
 *
 * @param servers the cached active list
 * @param serverIds the ids to reorder, in their new order
 */
export function applyServerOrder(
	servers: MinecraftServer[],
	serverIds: string[]
): MinecraftServer[] {
	const listedIds = new Set(serverIds)
	const serversById = new Map(servers.map((server) => [server.id, server]))
	const reordered = serverIds.flatMap((serverId) => {
		const server = serversById.get(serverId)
		return server ? [server] : []
	})
	let nextSlot = 0
	return servers.map((server) =>
		listedIds.has(server.id) ? reordered[nextSlot++] : server
	)
}

/**
 * Saves the display order of the active servers. The list is updated at once and restored if the
 * save fails; the lists are reloaded afterwards either way.
 *
 * @param queryClient the cache the active list is read from and written to
 * @param projectId the project from the route
 * @param serverIds the listed server ids in their new order
 */
export async function reorderMinecraftServers(
	queryClient: QueryClient,
	projectId: string,
	serverIds: string[]
): Promise<void> {
	const queryKey = queryKeys.minecraftServers(projectId, false)
	const previous = queryClient.getQueryData<MinecraftServer[]>(queryKey)
	queryClient.setQueryData<MinecraftServer[]>(queryKey, (current) =>
		current ? applyServerOrder(current, serverIds) : current
	)
	try {
		requireOk(
			await api.PUT("/api/v1/projects/{projectId}/minecraft/servers/order", {
				params: { path: { projectId } },
				body: { server_ids: serverIds },
			})
		)
	} catch (error) {
		if (previous) {
			queryClient.setQueryData(queryKey, previous)
		}
		throw error
	} finally {
		await invalidateServerLists(queryClient, projectId)
	}
}

export async function renameMinecraftServer(
	queryClient: QueryClient,
	projectId: string,
	server: MinecraftServer,
	name: string
): Promise<void> {
	try {
		requireOk(
			await api.POST(
				"/api/v1/projects/{projectId}/minecraft/servers/{serverId}/rename",
				{
					params: { path: { projectId, serverId: server.id } },
					body: { name, expected_revision: server.revision },
				}
			)
		)
	} finally {
		await invalidateServerLists(queryClient, projectId)
	}
}
