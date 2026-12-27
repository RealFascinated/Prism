import { infiniteQueryOptions, queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { queryKeys } from "@/lib/queries/keys"
import { type AuditFilters, auditQueryParams } from "@/lib/project/audit"

export function apiKeysQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.apiKeys(projectId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/api-keys", {
					params: { path: { projectId } },
				})
			),
	})
}

export function projectMembersQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.projectMembers(projectId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/members", {
					params: { path: { projectId } },
				})
			),
	})
}

export function orgMembersQuery(orgId: string) {
	return queryOptions({
		queryKey: queryKeys.orgMembers(orgId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/orgs/{orgId}/members", {
					params: { path: { orgId } },
				})
			),
	})
}

export function orgInvitesQuery(orgId: string) {
	return queryOptions({
		queryKey: queryKeys.orgInvites(orgId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/orgs/{orgId}/invites", {
					params: { path: { orgId } },
				})
			),
	})
}

/** Pages of audit events, newest first. */
export function orgAuditEventsQuery(orgId: string, filters: AuditFilters) {
	return infiniteQueryOptions({
		queryKey: queryKeys.orgAuditEvents(orgId, filters),
		initialPageParam: undefined as string | undefined,
		queryFn: async ({ pageParam }) =>
			requireData(
				await api.GET("/api/v1/orgs/{orgId}/audit-events", {
					params: {
						path: { orgId },
						query: auditQueryParams(filters, new Date(), pageParam),
					},
				})
			),
		getNextPageParam: (lastPage) => lastPage.nextCursor ?? undefined,
	})
}

export const accessTokensQuery = queryOptions({
	queryKey: queryKeys.accessTokens(),
	queryFn: async () => requireData(await api.GET("/api/v1/user/access-tokens")),
	staleTime: 0,
})

type MetricDataSelection = components["schemas"]["MetricDataSelection"]

/** Metrics no dashboard uses that have not reported for a long time. */
export function unusedMetricsQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.unusedMetrics(projectId),
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/metrics/unused", {
					params: { path: { projectId } },
				})
			),
	})
}

/** How many points deleting `selection` would remove. */
export function metricDataPreviewQuery(
	projectId: string,
	selection: MetricDataSelection
) {
	return queryOptions({
		queryKey: queryKeys.metricDataPreview(projectId, selection),
		queryFn: async () =>
			requireData(
				await api.POST("/api/v1/projects/{projectId}/metrics/data/preview", {
					params: { path: { projectId } },
					body: selection,
				})
			),
	})
}
