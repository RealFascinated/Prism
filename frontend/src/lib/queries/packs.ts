import { queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { toProjectPack, toProjectType, type ProjectType } from "../entities"
import { queryKeys } from "./keys"

/** The type a project gets when none is chosen; the server applies the same default. */
export const defaultProjectType = "generic"

export const projectTypesQuery = queryOptions({
	queryKey: queryKeys.projectTypes(),
	queryFn: async () =>
		requireData(await api.GET("/api/v1/project-types")).map(toProjectType),
})

export function projectPackQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.projectPack(projectId),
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
