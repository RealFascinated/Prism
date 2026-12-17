import { queryOptions, type QueryClient } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { requireData, requireOk } from "../api-request"
import { queryKeys } from "./keys"

export type MinecraftDomain = components["schemas"]["MinecraftDomainResponse"]
export type MinecraftDomainRequest =
	components["schemas"]["MinecraftDomainRequest"]
export type MinecraftDomainUpdateRequest =
	components["schemas"]["MinecraftDomainUpdateRequest"]

export function minecraftDomainsQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.minecraftDomains(projectId),
		queryFn: async () =>
			requireData<MinecraftDomain[]>(
				await api.GET("/api/v1/projects/{projectId}/minecraft/domains", {
					params: { path: { projectId } },
				})
			),
	})
}

export async function createMinecraftDomain(
	queryClient: QueryClient,
	projectId: string,
	body: MinecraftDomainRequest
) {
	const created = requireData(
		await api.POST("/api/v1/projects/{projectId}/minecraft/domains", {
			params: { path: { projectId } },
			body,
		})
	)
	await invalidateMinecraftDomains(queryClient, projectId)
	return created
}

export async function updateMinecraftDomain(
	queryClient: QueryClient,
	projectId: string,
	domainId: string,
	body: MinecraftDomainUpdateRequest
) {
	const updated = requireData(
		await api.PUT("/api/v1/projects/{projectId}/minecraft/domains/{domainId}", {
			params: { path: { projectId, domainId } },
			body,
		})
	)
	await invalidateMinecraftDomains(queryClient, projectId)
	return updated
}

export async function deleteMinecraftDomain(
	queryClient: QueryClient,
	projectId: string,
	domainId: string,
	expectedRevision: number
) {
	requireOk(
		await api.DELETE(
			"/api/v1/projects/{projectId}/minecraft/domains/{domainId}",
			{
				params: {
					path: { projectId, domainId },
					query: { expectedRevision },
				},
			}
		)
	)
	await invalidateMinecraftDomains(queryClient, projectId)
}

async function invalidateMinecraftDomains(
	queryClient: QueryClient,
	projectId: string
) {
	await queryClient.invalidateQueries({
		queryKey: queryKeys.minecraftDomains(projectId),
	})
}
