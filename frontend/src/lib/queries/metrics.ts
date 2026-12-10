import { queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"

/** Metrics of the project whose name starts with `prefix`. */
export function metricsQuery(projectId: string, prefix = "", limit = 200) {
	return queryOptions({
		queryKey: queryKeys.metrics(projectId, prefix, limit),
		staleTime: 30_000,
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/metrics", {
					params: {
						path: { projectId },
						query: { prefix: prefix || undefined, limit },
					},
				})
			),
	})
}

/** The label keys of one metric, with how many values and series each has. */
export function metricLabelsQuery(projectId: string, metric: string) {
	return queryOptions({
		queryKey: queryKeys.metricLabels(projectId, metric),
		staleTime: 30_000,
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/metrics/{metric}/labels", {
					params: { path: { projectId, metric } },
				})
			),
	})
}

/** Values of one label of a metric that start with `prefix`. */
export function metricLabelValuesQuery(
	projectId: string,
	metric: string,
	key: string,
	prefix = ""
) {
	return queryOptions({
		queryKey: queryKeys.metricLabelValues(projectId, metric, key, prefix),
		staleTime: 30_000,
		queryFn: async () =>
			requireData(
				await api.GET(
					"/api/v1/projects/{projectId}/metrics/{metric}/labels/{key}/values",
					{
						params: {
							path: { projectId, metric, key },
							query: { prefix: prefix || undefined, limit: 50 },
						},
					}
				)
			),
	})
}

/** Series in the project against the limits, and the metrics with the most series. */
export function metricCardinalityQuery(projectId: string) {
	return queryOptions({
		queryKey: queryKeys.metricCardinality(projectId),
		staleTime: 30_000,
		queryFn: async () =>
			requireData(
				await api.GET("/api/v1/projects/{projectId}/metrics/cardinality", {
					params: { path: { projectId }, query: { limit: 100 } },
				})
			),
	})
}
