import { infiniteQueryOptions, queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { revisionPageSize } from "../revisions"
import { queryKeys } from "./keys"

/** Pages of revisions, newest first. */
export function dashboardRevisionsQuery(
	projectId: string,
	dashboardId: string
) {
	return infiniteQueryOptions({
		queryKey: queryKeys.dashboardRevisions(projectId, dashboardId),
		initialPageParam: undefined as string | undefined,
		queryFn: async ({ pageParam }) =>
			requireData(
				await api.GET(
					"/api/v1/projects/{projectId}/dashboards/{dashboardId}/revisions",
					{
						params: {
							path: { projectId, dashboardId },
							query: { cursor: pageParam, limit: revisionPageSize },
						},
					}
				)
			),
		getNextPageParam: (lastPage) => lastPage.nextCursor ?? undefined,
	})
}

export function dashboardRevisionQuery(
	projectId: string,
	dashboardId: string,
	revisionNumber: number
) {
	return queryOptions({
		queryKey: queryKeys.dashboardRevision(
			projectId,
			dashboardId,
			revisionNumber
		),
		queryFn: async () =>
			requireData(
				await api.GET(
					"/api/v1/projects/{projectId}/dashboards/{dashboardId}/revisions/{revisionNumber}",
					{ params: { path: { projectId, dashboardId, revisionNumber } } }
				)
			),
	})
}

/** Saves the revision's content as a new revision and returns the dashboard. */
export async function restoreDashboardRevision(
	projectId: string,
	dashboardId: string,
	revisionNumber: number
) {
	return requireData(
		await api.POST(
			"/api/v1/projects/{projectId}/dashboards/{dashboardId}/revisions/{revisionNumber}/restore",
			{ params: { path: { projectId, dashboardId, revisionNumber } } }
		)
	)
}
