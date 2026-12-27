import { queryOptions } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { parseDashboardDefinition } from "@/lib/dashboard/dashboard-definition"
import { queryKeys } from "@/lib/queries/keys"

export function dashboardsQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.dashboards(projectId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/dashboards", {
					params: { path: { projectId } },
				})
			),
	})
}

export function dashboardQuery(projectId: string, dashboardId: string) {
	return queryOptions({
		queryKey: queryKeys.dashboard(projectId, dashboardId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/dashboards/{dashboardId}", {
					params: { path: { projectId, dashboardId } },
				})
			),
	})
}

export function overviewDashboardQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.overviewDashboard(projectId),
		queryFn: async () =>
			parseDashboardDefinition(
				requireData(
					await api.GET("/api/v1/projects/{projectId}/overview-dashboard", {
						params: { path: { projectId } },
					})
				)
			),
	})
}
