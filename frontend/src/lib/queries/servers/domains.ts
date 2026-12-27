import { queryOptions, type QueryClient } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData, requireOk } from "@/lib/http/api-request"
import { queryKeys } from "@/lib/queries/keys"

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
	try {
		return requireData(
			await api.POST("/api/v1/projects/{projectId}/minecraft/domains", {
				params: { path: { projectId } },
				body,
			})
		)
	} finally {
		await invalidateMinecraftDomains(queryClient, projectId)
	}
}

export async function updateMinecraftDomain(
	queryClient: QueryClient,
	projectId: string,
	domainId: string,
	body: MinecraftDomainUpdateRequest
) {
	try {
		return requireData(
			await api.PUT(
				"/api/v1/projects/{projectId}/minecraft/domains/{domainId}",
				{
					params: { path: { projectId, domainId } },
					body,
				}
			)
		)
	} finally {
		await invalidateMinecraftDomains(queryClient, projectId)
	}
}

export async function deleteMinecraftDomain(
	queryClient: QueryClient,
	projectId: string,
	domainId: string,
	expectedRevision: number
) {
	try {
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
	} finally {
		await invalidateMinecraftDomains(queryClient, projectId)
	}
}

async function invalidateMinecraftDomains(
	queryClient: QueryClient,
	projectId: string
) {
	await queryClient.invalidateQueries({
		queryKey: queryKeys.minecraftDomains(projectId),
	})
}

/**
 * Maps each domain host to the display name the project gave it; hosts without a name are left out.
 *
 * @param domains the project's domains
 */
export function domainDisplayNames(
	domains: MinecraftDomain[]
): Map<string, string> {
	return new Map(
		domains.flatMap((domain): [string, string][] =>
			domain.display_name === undefined
				? []
				: [[domain.host, domain.display_name]]
		)
	)
}
