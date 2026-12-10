import { useQuery } from "@tanstack/react-query"
import { useEffect, useState } from "react"
import { api } from "./api"
import { toApiError } from "./api-error"
import { eventNamesQuery } from "./queries/events"
import {
	metricLabelsQuery,
	metricLabelValuesQuery,
	metricsQuery,
} from "./queries/metrics"
import { queryKeys } from "./queries/keys"

/** Follows `value` after it has stopped changing for `delayMs`. */
export function useDebounced<T>(value: T, delayMs: number) {
	const [debounced, setDebounced] = useState(value)
	useEffect(() => {
		const timer = setTimeout(() => setDebounced(value), delayMs)
		return () => clearTimeout(timer)
	}, [value, delayMs])
	return debounced
}

/** Event names that start with `prefix`, most useful first as the server orders them. */
export function useEventNameSuggestions(
	projectId: string,
	prefix: string,
	enabled: boolean
) {
	const debounced = useDebounced(prefix, 250)
	return useQuery({
		...eventNamesQuery(projectId, debounced),
		enabled,
		select: (names) =>
			names.flatMap((entry) => (entry.name ? [entry.name] : [])),
	})
}

/** Property keys seen on events, narrowed to one event when a name is given. */
export function usePropertyKeys(
	projectId: string,
	eventName: string | undefined,
	enabled: boolean
) {
	return useQuery({
		queryKey: queryKeys.propertyKeys(projectId, eventName ?? ""),
		enabled,
		staleTime: 30_000,
		queryFn: async () => {
			const { data, error, response } = await api.GET(
				"/api/v1/projects/{projectId}/properties",
				{
					params: {
						path: { projectId },
						query: { event_name: eventName || undefined, limit: 200 },
					},
				}
			)
			if (!data) {
				throw toApiError(error, response)
			}
			return [
				...new Set(data.flatMap((entry) => (entry.key ? [entry.key] : []))),
			]
		},
	})
}

/** Values recently seen for a property, narrowed by the typed prefix on the server. */
export function usePropertyValueSuggestions(
	projectId: string,
	key: string,
	eventName: string | undefined,
	prefix: string,
	enabled: boolean
) {
	const debounced = useDebounced(prefix, 250)
	return useQuery({
		queryKey: queryKeys.propertyValues(
			projectId,
			key,
			eventName ?? "",
			debounced
		),
		enabled: enabled && key !== "",
		staleTime: 30_000,
		queryFn: async () => {
			const { data, error, response } = await api.GET(
				"/api/v1/projects/{projectId}/properties/{key}/values",
				{
					params: {
						path: { projectId, key },
						query: {
							prefix: debounced || undefined,
							event_name: eventName || undefined,
							limit: 50,
						},
					},
				}
			)
			if (!data) {
				throw toApiError(error, response)
			}
			return data.values.map((entry) => entry.value)
		},
	})
}

/** Metrics whose name starts with `prefix`, with their kind. */
export function useMetricSuggestions(
	projectId: string,
	prefix: string,
	enabled: boolean
) {
	const debounced = useDebounced(prefix, 250)
	return useQuery({
		...metricsQuery(projectId, debounced, 50),
		enabled,
	})
}

/** The kind of the named metric, once the project's metric list has loaded it. */
export function useMetricKind(projectId: string, metric: string) {
	return useQuery({
		...metricsQuery(projectId, metric, 50),
		enabled: metric !== "",
		select: (metrics) => metrics.find((entry) => entry.name === metric)?.kind,
	}).data
}

/** Label keys of a metric, for group-by and filter suggestions. */
export function useMetricLabelKeys(
	projectId: string,
	metric: string,
	enabled: boolean
) {
	return useQuery({
		...metricLabelsQuery(projectId, metric),
		enabled: enabled && metric !== "",
		select: (labels) =>
			(labels.keys ?? []).flatMap((entry) => (entry.key ? [entry.key] : [])),
	})
}

/** Values of one label of a metric, narrowed by the typed prefix on the server. */
export function useMetricLabelValueSuggestions(
	projectId: string,
	metric: string,
	key: string,
	prefix: string,
	enabled: boolean
) {
	const debounced = useDebounced(prefix, 250)
	return useQuery({
		...metricLabelValuesQuery(projectId, metric, key, debounced),
		enabled: enabled && metric !== "" && key !== "",
		select: (values) =>
			values.flatMap((entry) => (entry.value ? [entry.value] : [])),
	})
}
