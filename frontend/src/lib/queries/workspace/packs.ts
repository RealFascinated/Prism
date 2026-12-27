import { queryOptions } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import {
	toProjectPack,
	toProjectType,
	type ProjectType,
} from "@/lib/project/entities"
import { queryKeys } from "@/lib/queries/keys"

/** The type a project gets when none is chosen; the server applies the same default. */
export const defaultProjectType = "generic"

/**
 * Project types and packs come from the server's registry and a project's type never
 * changes after creation, so they only change with a backend deploy. An hour keeps the
 * sidebar and route from refetching them on every visit.
 */
const packStaleMs = 60 * 60 * 1000

export const projectTypesQuery = queryOptions({
	queryKey: queryKeys.projectTypes(),
	staleTime: packStaleMs,
	queryFn: async () =>
		requireData(await api.GET("/api/v1/project-types")).map(toProjectType),
})

export function projectPackQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.projectPack(projectId),
		staleTime: packStaleMs,
		queryFn: async () =>
			toProjectPack(
				requireData(
					await api.GET("/api/v1/projects/{projectId}/pack", {
						params: { path: { projectId } },
					})
				)
			),
	})
}

/**
 * The label for a project's stored type. A type the server no longer lists shows
 * its raw name, so the project stays identifiable instead of looking untyped.
 */
export function projectTypeLabel(
	projectTypes: readonly ProjectType[],
	type: string
): string {
	return (
		projectTypes.find((projectType) => projectType.type === type)?.label ?? type
	)
}
