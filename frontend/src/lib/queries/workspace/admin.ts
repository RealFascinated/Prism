import { queryOptions } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { toMetricsLocation } from "@/lib/project/entities"
import { queryKeys } from "@/lib/queries/keys"

export const adminMetricsQuery = queryOptions({
	queryKey: queryKeys.adminMetrics(),
	queryFn: async () =>
		toMetricsLocation(requireData(await api.GET("/api/v1/admin/metrics"))),
})

export const adminGeoStatusQuery = queryOptions({
	queryKey: queryKeys.adminGeo(),
	queryFn: async () => requireData(await api.GET("/api/v1/admin/geo")),
})
