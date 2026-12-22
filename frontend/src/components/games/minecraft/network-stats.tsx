import { Timestamp } from "@/components/timestamp"
import { useQuery } from "@tanstack/react-query"
import {
	figure,
	processingMessage,
	type StatItem,
} from "@/components/games/minecraft/page-kit"
import { formatDate } from "@/lib/format"
import type { ReactNode } from "react"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import { type PresencePin, presenceQuery } from "@/lib/queries/network"
import {
	dailyTemplate,
	isBuilding,
	playerMetric,
	playerQuery,
	playerScope,
	seriesValues,
	sessionTemplate,
	tableFigures,
} from "@/lib/queries/players"
import {
	isPresenceStale,
	isWindowComplete,
	newPlayerWindows,
	windowChange,
	type WindowChange,
} from "@/lib/network-stats"
import type { TimeRange } from "@/lib/time-range"

/** What every network card receives from the page once its pin is known. */
export type NetworkSectionProps = {
	projectId: string
	/** The server filter of the page, or undefined for the whole network. */
	serverId: string | undefined
	range: TimeRange
	pin: PresencePin
	/** Epoch milliseconds the page resolved at. */
	now: number
	/** The auto-refresh interval in milliseconds, or false when auto-refresh is off. */
	refetchInterval: number | false
	locale: string
}

/** The query state a presence card passes to its GameQueryState. */
type PresenceQueryState = {
	isPending: boolean
	error: unknown
	refetch: () => unknown
}

/**
 * The GameQueryState props of a presence answer: its building and over-budget states, and the
 * note for a window that starts before the retained history.
 *
 * @param query the card's query
 * @param answer the card's answer, once it has loaded
 * @param hasData whether the answer holds the card's figure
 */
export function presenceStateProps(
	query: PresenceQueryState,
	answer: GameAnalyticsResponse | undefined,
	hasData: boolean
) {
	const presence = answer?.presence
	const building = presence?.status === "building"
	const overBudget = presence?.status === "over_budget"
	return {
		pending: query.isPending,
		error: query.error,
		onRetry: () => void query.refetch(),
		empty: !hasData || building || overBudget,
		emptyMessage: building
			? processingMessage
			: overBudget
				? "This range is too large to count."
				: undefined,
	}
}

/**
 * A strip figure from a presence answer: a dash with the reason while it loads, fails, is still
 * building or is over budget, else the formatted value and its detail.
 *
 * @param label the figure's label
 * @param query the figure's query state
 * @param answer the figure's answer, once it has loaded
 * @param value the figure, or null when the answer holds none
 * @param detail the line under a known figure
 * @param locale the page locale
 */
export function presenceStat(
	label: string,
	query: PresenceQueryState,
	answer: GameAnalyticsResponse | undefined,
	value: number | null,
	detail: ReactNode,
	locale: string
): StatItem {
	const state = presenceStateProps(query, answer, value !== null)
	if (state.pending) {
		return { label, value: "–", pending: true }
	}
	if (state.error !== null && state.error !== undefined) {
		return { label, value: "–", detail: "Could not load.", warn: true }
	}
	if (state.empty) {
		return { label, value: "–", detail: state.emptyMessage ?? "No data." }
	}
	return { label, value: figure(value, "number", 0, locale), detail }
}

/**
 * Distinct players seen in the retained history up to the pinned instant.
 *
 * @param props the network section props
 */
export function usePlayersTotalStat(props: NetworkSectionProps): StatItem {
	const query = useQuery({
		...presenceQuery(props.projectId, {
			template: playerScope(props.serverId),
			range: { from: props.pin.historyFrom, to: props.pin.asOf },
			presence: { measure: "retained_reach" },
			pin: props.pin,
		}),
		refetchInterval: props.refetchInterval,
	})
	return presenceStat(
		"Unique players (all time)",
		query,
		query.data,
		query.data?.presence?.retained_reach ?? null,
		`Since ${formatDate(props.pin.historyFrom, props.locale)}`,
		props.locale
	)
}

/**
 * The text of a window change: the change against the previous window, or why there is none.
 *
 * @param change the change between the two windows
 * @param locale the page locale
 */
function changeText(change: WindowChange, locale: string): string | undefined {
	if (change.state === "unavailable") {
		return undefined
	}
	if (change.state === "no_baseline") {
		return "None in the 7 days before"
	}
	const sign = change.delta >= 0 ? "+" : "−"
	const percent = figure(Math.abs(change.percent), "number", 1, locale)
	return `${sign}${percent}% vs the 7 days before`
}

/**
 * Players whose first retained observation falls in the last seven days, against the seven days
 * before them. Both windows end at the pinned instant.
 *
 * @param props the network section props
 */
export function useNewPlayersStat(props: NetworkSectionProps): StatItem {
	const windows = newPlayerWindows(Date.parse(props.pin.asOf))
	const options = (range: { from: string; to: string }) => ({
		template: playerScope(props.serverId),
		range,
		presence: { measure: "first_observed_count" as const },
		pin: props.pin,
	})
	const current = useQuery({
		...presenceQuery(props.projectId, options(windows.current)),
		refetchInterval: props.refetchInterval,
	})
	const previous = useQuery({
		...presenceQuery(props.projectId, options(windows.previous)),
		refetchInterval: props.refetchInterval,
	})
	const currentCount = current.data?.presence?.first_observed_count ?? null
	const previousCount = previous.data?.presence?.first_observed_count ?? null
	const change = windowChange(
		currentCount,
		previousCount,
		isWindowComplete(
			Date.parse(windows.previous.from),
			Date.parse(props.pin.historyFrom)
		)
	)
	return presenceStat(
		"New players (last 7 days)",
		{
			isPending: current.isPending || previous.isPending,
			error: current.error ?? previous.error,
			refetch: () => undefined,
		},
		current.data,
		currentCount,
		changeText(change, props.locale),
		props.locale
	)
}

/**
 * Returning players as the daily average over the page range. The daily actor metric counts
 * players active on a day who had been seen before, so it is read as an average of days, not
 * summed across them.
 *
 * @param props the network section props
 */
export function useReturningPlayersStat(props: NetworkSectionProps): StatItem {
	const query = useQuery({
		...playerQuery(
			props.projectId,
			dailyTemplate([playerMetric.returningActors], props.serverId),
			props.range
		),
		refetchInterval: props.refetchInterval,
	})
	const label = "Returning (selected range)"
	if (query.isPending) {
		return { label, value: "–", pending: true }
	}
	if (query.error !== null) {
		return { label, value: "–", detail: "Could not load.", warn: true }
	}
	const response = query.data
	const building = isBuilding(response)
	const values = seriesValues(response, playerMetric.returningActors)
	const known = values.filter((value): value is number => value !== null)
	if (building || known.length === 0) {
		return {
			label,
			value: "–",
			detail: building ? processingMessage : "No data.",
		}
	}
	const average = known.reduce((sum, value) => sum + value, 0) / known.length
	return {
		label,
		value: figure(average, "number", 0, props.locale),
		detail: "Daily average",
	}
}

/**
 * The session figures of the page scope: sessions, sessions per player and average session length.
 *
 * @param props the network section props
 */
export function useSessionActivityStats(
	props: NetworkSectionProps
): StatItem[] {
	const query = useQuery({
		...playerQuery(
			props.projectId,
			sessionTemplate(
				[
					playerMetric.sessions,
					playerMetric.sessionsPerActor,
					playerMetric.avgSessionMs,
				],
				props.serverId
			),
			props.range
		),
		refetchInterval: props.refetchInterval,
	})
	const figures = query.data
		? tableFigures(query.data)
		: new Map<string, number | null>()
	const valueOf = (metric: string) => figures.get(metric) ?? null
	const item = (
		label: string,
		value: number | null,
		format: "number" | "duration_ms",
		decimals: number
	): StatItem => {
		if (query.isPending) {
			return { label, value: "–", pending: true }
		}
		if (query.error !== null) {
			return { label, value: "–", detail: "Could not load.", warn: true }
		}
		return { label, value: figure(value, format, decimals, props.locale) }
	}
	return [
		item(
			"Sessions (selected range)",
			valueOf(playerMetric.sessions),
			"number",
			0
		),
		item(
			"Sessions per player (selected range)",
			valueOf(playerMetric.sessionsPerActor),
			"number",
			1
		),
		item(
			"Average session (selected range)",
			valueOf(playerMetric.avgSessionMs),
			"duration_ms",
			0
		),
	]
}

/**
 * Players connected at the last covered instant. Once the answer is older than the stale
 * threshold the figure stays and its detail warns.
 *
 * @param props the network section props
 * @param answer the page's presence series, which already holds the current count
 * @param query the state of that series
 */
export function onlineNowStat(
	props: NetworkSectionProps,
	answer: GameAnalyticsResponse | undefined,
	query: PresenceQueryState
): StatItem {
	const stale =
		isPresenceStale(Date.parse(props.pin.asOf), props.now) ||
		answer?.presence?.stale === true
	const item = presenceStat(
		"Online now",
		query,
		answer,
		answer?.presence?.series?.[0]?.current ?? null,
		undefined,
		props.locale
	)
	return stale && !item.pending && item.detail === undefined
		? {
				...item,
				detail: (
					<>
						No data since <Timestamp value={props.pin.asOf} />
					</>
				),
				warn: true,
			}
		: item
}

/**
 * The highest concurrent count in the requested range, with the time it was reached.
 *
 * @param answer the presence series
 * @param query the state of that series
 * @param locale the page locale
 * @param label the heading identifying the peak window
 */
export function peakOnlineStat(
	answer: GameAnalyticsResponse | undefined,
	query: PresenceQueryState,
	locale: string,
	label = "Peak online"
): StatItem {
	const series = answer?.presence?.series?.[0]
	const peakTime = series?.peak_time
	return presenceStat(
		label,
		query,
		answer,
		series?.peak ?? null,
		answer?.presence?.quality === "partial" ? (
			"Partial history"
		) : typeof peakTime === "number" ? (
			<Timestamp value={peakTime} />
		) : undefined,
		locale
	)
}
