import { useQuery } from "@tanstack/react-query"
import { useEffect, useState } from "react"
import { api } from "./api"
import { toApiError } from "./api-error"
import { eventNamesQuery } from "./queries/events"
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
