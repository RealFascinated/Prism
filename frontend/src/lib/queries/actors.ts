import { queryOptions, type QueryClient } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "../api"
import { ApiError } from "../api-error"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"

export type ActorPreset = components["schemas"]["ActorPresetResponse"]
export type ActorKind = components["schemas"]["ActorKindResponse"]
export type ActorKindRequest = components["schemas"]["ActorKindRequest"]

export function actorPresetsQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.actorPresets(projectId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/actor-presets", {
					params: { path: { projectId } },
				})
			),
	})
}

export function actorKindsQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.actorKinds(projectId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/actor-kinds", {
					params: { path: { projectId } },
				})
			),
	})
}

/**
 * Enables a kind (`expectedRevision` 0) or stages new rules for an enabled one
 * (the revision the editor loaded). Reloads the project's queries after a save and
 * after a `version_conflict`, so the screen shows what the server now holds. The
 * client is a parameter so tests can answer requests without a backend.
 */
export async function saveActorKind(
	queryClient: QueryClient,
	projectId: string,
	kind: string,
	request: ActorKindRequest,
	client: Pick<typeof api, "PUT"> = api
): Promise<ActorKind> {
	try {
		const savedKind = requireData(
			await client.PUT("/api/v1/projects/{projectId}/actor-kinds/{kind}", {
				params: { path: { projectId, kind } },
				body: request,
			})
		)
		await queryClient.invalidateQueries({
			queryKey: queryKeys.project(projectId),
		})
		return savedKind
	} catch (error) {
		if (error instanceof ApiError && error.code === "version_conflict") {
			await queryClient.invalidateQueries({
				queryKey: queryKeys.project(projectId),
			})
		}
		throw error
	}
}
