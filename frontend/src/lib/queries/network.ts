import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { ApiError } from "../api-error"
import type { TimeRange } from "../time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "./game-analytics"
import { queryKeys } from "./keys"
import { type PlayerQueryTemplate, playerScope } from "./players"
import { resolveAt } from "./server-analytics"

export type PresenceOptions = components["schemas"]["QueryPresence"]
export type PresenceResult = components["schemas"]["PresenceResult"]
export type PresenceSeries = components["schemas"]["Series"]
/**
 * The grouped counts of an acquisition breakdown. The generated `PresenceResult.acquisition` type
 * points at an unrelated schema of the same name, so the shape is declared here.
 */
export type PresenceAcquisition = {
	total: number
	incomplete: number
	groups: { label: string; count: number }[]
	remainder: number
}

/**
 * The snapshot the page's first presence answer read. Every other presence answer on the page
 * passes these values back, so all cards show the same instant of the same data.
 */
export type PresencePin = {
	/** The instant the page is current at (H), ISO-8601. */
	asOf: string
	/** The first covered instant of the retained history, ISO-8601. */
	historyFrom: string
	snapshotRevision: number
}

/** The options of one presence request, without its pin and range resolution. */
export type PresenceRequestOptions = {
	template: PlayerQueryTemplate
	range: TimeRange
	presence: PresenceOptions
	/** Bucket width of a presence series; `auto` lets the server pick it for the range. */
	interval?: GameAnalyticsRequest["interval"]
	acquisitionDimension?: string
	/** Absent for the answer that establishes the pin. */
	pin?: PresencePin
}

/** The error code of an answer whose snapshot the data has moved past. */
const snapshotMovedCode = "presence_snapshot_moved"

/**
 * Whether a request failed because the data moved past the page's pinned snapshot. The page
 * then re-reads the pin and every answer that depends on it.
 *
 * @param error the query error
 */
export function isSnapshotMoved(error: unknown): boolean {
	return error instanceof ApiError && error.code === snapshotMovedCode
}

/**
 * The retry rule of presence queries: a transient failure is retried twice, but a moved snapshot
 * is never retried, because the same request can only fail again.
 *
 * @param failureCount how many times the query has failed so far
 * @param error the error of the latest failure
 */
export function presenceRetry(failureCount: number, error: unknown): boolean {
	return !isSnapshotMoved(error) && failureCount < 2
}

/**
 * The request for one presence measure over a range. The range is resolved when the query runs,
 * so a refresh reads the newest data; a pin fixes the instant and the snapshot.
 *
 * @param options the request options
 * @param now the time the range's relative ends count from
 */
export function presenceRequest(
	options: PresenceRequestOptions,
	now: Date
): GameAnalyticsRequest {
	const instants = resolveAt(options.range, now)
	return {
		...options.template,
		from: instants.from.toISOString(),
		to: instants.to.toISOString(),
		...(options.interval === undefined ? {} : { interval: options.interval }),
		...(options.acquisitionDimension === undefined
			? {}
			: { acquisition_dimension: options.acquisitionDimension }),
		presence: {
			...options.presence,
			...(options.pin === undefined
				? {}
				: {
						as_of: options.pin.asOf,
						snapshot_revision: options.pin.snapshotRevision,
					}),
		},
	}
}

/**
 * The presence series of a range: the first answer of a network page. Its instant and snapshot
 * pin every other card, so the page, its loader and the chart all share these options.
 *
 * @param serverId the server the page is filtered to, or undefined for the whole network
 * @param range the page range
 */
export function networkSeriesOptions(
	serverId: string | undefined,
	range: TimeRange
): PresenceRequestOptions {
	return {
		template: playerScope(serverId),
		range,
		presence: { measure: "presence_series" },
		interval: "auto",
	}
}

/**
 * The query cache key of a presence request. The key holds the whole request options, so a
 * changed range, filter, measure, dimension or pin loads again.
 *
 * @param projectId the project from the route
 * @param options the request options
 */
export function presenceQueryKey(
	projectId: string,
	options: PresenceRequestOptions
) {
	return queryKeys.gameAnalytics(projectId, { view: "network", options })
}

/**
 * A presence answer for a project. Pass the pin of an earlier answer to read the same snapshot;
 * the query stays disabled until the pin is known, so no card reads a different instant.
 *
 * @param projectId the project from the route
 * @param options the request options
 */
export function presenceQuery(
	projectId: string,
	options: PresenceRequestOptions
) {
	return queryOptions({
		queryKey: presenceQueryKey(projectId, options),
		queryFn: ({ signal }) =>
			fetchGameAnalytics(
				projectId,
				presenceRequest(options, new Date()),
				signal
			),
		retry: presenceRetry,
	})
}

/**
 * Whether a value has the keys of an acquisition breakdown.
 *
 * @param value a field of a presence answer
 */
function isAcquisitionBreakdown(value: unknown): value is PresenceAcquisition {
	return (
		typeof value === "object" &&
		value !== null &&
		"total" in value &&
		"incomplete" in value &&
		"groups" in value &&
		"remainder" in value
	)
}

/**
 * The acquisition breakdown of an answer, or undefined when the answer carries none.
 *
 * @param response an `acquisition_breakdown` answer
 */
export function acquisitionOf(
	response: GameAnalyticsResponse
): PresenceAcquisition | undefined {
	const acquisition: unknown = response.presence?.acquisition
	return isAcquisitionBreakdown(acquisition) ? acquisition : undefined
}

/**
 * The pin an answer establishes, or undefined while the history is still building and the answer
 * carries no instant.
 *
 * @param response a presence answer
 */
export function pinOf(
	response: GameAnalyticsResponse
): PresencePin | undefined {
	const presence = response.presence
	if (
		presence?.as_of === undefined ||
		presence.history_from === undefined ||
		presence.snapshot_revision === undefined
	) {
		return undefined
	}
	return {
		asOf: presence.as_of,
		historyFrom: presence.history_from,
		snapshotRevision: presence.snapshot_revision,
	}
}
