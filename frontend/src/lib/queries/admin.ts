import { queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { toMetricsLocation } from "../entities"
import { queryKeys } from "./keys"

export const adminMetricsQuery = queryOptions({
	queryKey: queryKeys.adminMetrics(),
	queryFn: async () =>
		toMetricsLocation(requireData(await api.GET("/api/v1/admin/metrics"))),
})

export const adminGeoStatusQuery = queryOptions({
	queryKey: queryKeys.adminGeo(),
	queryFn: async () => requireData(await api.GET("/api/v1/admin/geo")),
})
