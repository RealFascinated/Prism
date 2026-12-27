import { queryOptions } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { toOrg, toProject } from "@/lib/project/entities"
import { queryKeys } from "@/lib/queries/keys"

export const orgsQuery = queryOptions({
	queryKey: queryKeys.orgs(),
	queryFn: async () => requireData(await api.GET("/api/v1/orgs")).map(toOrg),
})

export function projectsQuery(orgId: string) {
	return queryOptions({
		queryKey: queryKeys.orgProjects(orgId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/orgs/{orgId}/projects", {
					params: { path: { orgId } },
				})
			).map(toProject),
	})
}
