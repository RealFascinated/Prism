import { queryOptions, type QueryClient } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData, requireOk } from "@/lib/http/api-request"
import { queryKeys } from "@/lib/queries/keys"

export type MinecraftVoteSite =
	components["schemas"]["MinecraftVoteSiteResponse"]
export type MinecraftVoteSiteRequest =
	components["schemas"]["MinecraftVoteSiteRequest"]
export type MinecraftVoteSiteUpdateRequest =
	components["schemas"]["MinecraftVoteSiteUpdateRequest"]

export function minecraftVoteSitesQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.minecraftVoteSites(projectId),
		queryFn: async () =>
			requireData<MinecraftVoteSite[]>(
				await api.GET("/api/v1/projects/{projectId}/minecraft/vote-sites", {
					params: { path: { projectId } },
				})
			),
	})
}

export async function createMinecraftVoteSite(
	queryClient: QueryClient,
	projectId: string,
	body: MinecraftVoteSiteRequest
) {
	try {
		return requireData(
			await api.POST("/api/v1/projects/{projectId}/minecraft/vote-sites", {
				params: { path: { projectId } },
				body,
			})
		)
	} finally {
		await invalidateMinecraftVoteSites(queryClient, projectId)
	}
}

export async function updateMinecraftVoteSite(
	queryClient: QueryClient,
	projectId: string,
	siteId: string,
	body: MinecraftVoteSiteUpdateRequest
) {
	try {
		return requireData(
			await api.PUT(
				"/api/v1/projects/{projectId}/minecraft/vote-sites/{siteId}",
				{
					params: { path: { projectId, siteId } },
					body,
				}
			)
		)
	} finally {
		await invalidateMinecraftVoteSites(queryClient, projectId)
	}
}

export async function deleteMinecraftVoteSite(
	queryClient: QueryClient,
	projectId: string,
	siteId: string,
	expectedRevision: number
) {
	try {
		requireOk(
			await api.DELETE(
				"/api/v1/projects/{projectId}/minecraft/vote-sites/{siteId}",
				{
					params: {
						path: { projectId, siteId },
						query: { expectedRevision },
					},
				}
			)
		)
	} finally {
		await invalidateMinecraftVoteSites(queryClient, projectId)
	}
}

async function invalidateMinecraftVoteSites(
	queryClient: QueryClient,
	projectId: string
) {
	await queryClient.invalidateQueries({
		queryKey: queryKeys.minecraftVoteSites(projectId),
	})
}
