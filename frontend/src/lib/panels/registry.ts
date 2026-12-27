import { useQuery } from "@tanstack/react-query"
import { useEffect, useState } from "react"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { actorKindsQuery } from "@/lib/queries/actors"
import { eventNamesQuery } from "@/lib/queries/events"
import {
	metricLabelsQuery,
	metricLabelValuesQuery,
	metricsQuery,
} from "@/lib/queries/metrics"
import { queryKeys } from "@/lib/queries/keys"
import { actorIdField } from "@/lib/panels/property-keys"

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
			const data = requireData(
				await api.GET("/api/v1/projects/{projectId}/properties", {
					params: {
						path: { projectId },
						query: { event_name: eventName || undefined, limit: 200 },
					},
				})
			)
			return [
				...new Set(data.flatMap((entry) => (entry.key ? [entry.key] : []))),
			]
		},
	})
}

/**
 * Values recently seen for a property, narrowed by the typed prefix on the server. For
 * `actor_id` the values are the ids of `actorKind`, so suggestions never mix kinds.
 */
export function usePropertyValueSuggestions(
	projectId: string,
	key: string,
	eventName: string | undefined,
	prefix: string,
	enabled: boolean,
	actorKind: string | undefined
) {
	const debounced = useDebounced(prefix, 250)
	const kindScope = key === actorIdField ? (actorKind ?? "") : ""
	return useQuery({
		queryKey: queryKeys.propertyValues(
			projectId,
			key,
			eventName ?? "",
			debounced,
			kindScope
		),
		enabled:
			enabled && key !== "" && (key !== actorIdField || kindScope !== ""),
		staleTime: 30_000,
		queryFn: async () => {
			const data = requireData(
				await api.GET("/api/v1/projects/{projectId}/properties/{key}/values", {
					params: {
						path: { projectId, key },
						query: {
							prefix: debounced || undefined,
							event_name: eventName || undefined,
							limit: 50,
							actor_kind: kindScope || undefined,
						},
					},
				})
			)
			return data.values.map((entry) => entry.value)
		},
	})
}

/**
 * Fills an empty actor kind with `actor` when that is the project's only enabled kind, so a
 * panel or variable never asks for a choice that does not exist. `setKind` must be stable.
 */
export function useDefaultActorKind(
	projectId: string,
	current: string,
	setKind: (kind: string) => void
) {
	const kinds = useQuery(actorKindsQuery(projectId)).data
	const onlyActor = kinds?.length === 1 && kinds[0].kind === "actor"
	useEffect(() => {
		if (onlyActor && current === "") {
			setKind("actor")
		}
	}, [onlyActor, current, setKind])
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
			labels.keys.flatMap((entry) => (entry.key ? [entry.key] : [])),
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
