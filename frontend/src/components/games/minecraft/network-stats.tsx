import { useQuery } from "@tanstack/react-query"
import {
	Figures,
	figure,
	PlayerCard,
} from "@/components/games/minecraft/player-activity"
import { GameQueryState } from "@/components/game-query-state"
import { formatDateTime } from "@/lib/format"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import { type PresencePin, presenceQuery } from "@/lib/queries/network"
import { playerScope } from "@/lib/queries/players"
import {
	isPresenceStale,
	isWindowComplete,
	isWindowProvisional,
	newPlayerWindows,
	windowChange,
	type WindowChange,
} from "@/lib/network-stats"

/** What every network card receives from the page once its pin is known. */
export type NetworkSectionProps = {
	projectId: string
	/** The server filter of the page, or undefined for the whole network. */
	serverId: string | undefined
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
			? "History is still building."
			: overBudget
				? "This range is too large to count."
				: undefined,
		notices:
			presence?.quality === "partial"
				? ["Days before the retained history are not counted."]
				: [],
	}
}

/**
 * The Players (all time) card: distinct players seen in the retained history up to the pinned
 * instant, with the dates that bound it.
 *
 * @param props the network section props
 */
export function PlayersTotalCard(props: NetworkSectionProps) {
	const query = useQuery({
		...presenceQuery(props.projectId, {
			template: playerScope(props.serverId),
			range: { from: props.pin.historyFrom, to: props.pin.asOf },
			presence: { measure: "retained_reach" },
			pin: props.pin,
		}),
		refetchInterval: props.refetchInterval,
	})
	const response = query.data
	const reach = response?.presence?.retained_reach ?? null
	const provisional = isWindowProvisional(Date.parse(props.pin.asOf), props.now)
	const state = presenceStateProps(query, response, reach !== null)
	return (
		<PlayerCard title="Players (all time)">
			<GameQueryState
				{...state}
				notices={[
					...state.notices,
					...(provisional
						? ["Provisional: the latest days can still change."]
						: []),
				]}
			>
				<Figures
					items={[
						{
							label: "Players",
							value: figure(reach, "number", 0, props.locale),
						},
						{
							label: "From",
							value: formatDateTime(props.pin.historyFrom, props.locale),
						},
						{
							label: "To",
							value: formatDateTime(props.pin.asOf, props.locale),
						},
					]}
				/>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * The text of a window change: the change against the previous window, or why there is none.
 *
 * @param change the change between the two windows
 * @param locale the page locale
 */
function changeText(change: WindowChange, locale: string): string {
	if (change.state === "unavailable") {
		return "Comparison unavailable: the previous 7 days are not fully retained."
	}
	if (change.state === "no_baseline") {
		return "No players in the previous 7 days."
	}
	const sign = change.delta >= 0 ? "+" : "−"
	const delta = figure(Math.abs(change.delta), "number", 0, locale)
	const percent = figure(Math.abs(change.percent), "number", 1, locale)
	return `${sign}${delta} (${sign}${percent}%) vs previous 7 days`
}

/**
 * The New players card: players whose first retained observation falls in the last seven days,
 * against the seven days before them. Both windows end at the pinned instant.
 *
 * @param props the network section props
 */
export function NewPlayersCard(props: NetworkSectionProps) {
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
	const provisional = isWindowProvisional(Date.parse(props.pin.asOf), props.now)
	const query = {
		isPending: current.isPending || previous.isPending,
		error: current.error ?? previous.error,
		refetch: () => {
			void current.refetch()
			void previous.refetch()
		},
	}
	const state = presenceStateProps(query, current.data, currentCount !== null)
	return (
		<PlayerCard title="New players (last 7 days)">
			<GameQueryState
				{...state}
				notices={[
					...state.notices,
					...(provisional
						? ["Provisional: the latest days can still change."]
						: []),
				]}
			>
				<Figures
					items={[
						{
							label: "New players",
							value: figure(currentCount, "number", 0, props.locale),
						},
						{
							label: "Change",
							value: changeText(change, props.locale),
						},
					]}
				/>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * The Online now card: players connected at the last covered instant. Once the answer is older
 * than the stale threshold it shows the last measured value with a warning.
 *
 * @param props the network section props
 * @param props.answer the page's presence series, which already holds the current count
 * @param props.query the state of that series
 */
export function OnlineNowCard({
	answer,
	query,
	...props
}: NetworkSectionProps & {
	answer: GameAnalyticsResponse | undefined
	query: PresenceQueryState
}) {
	const current = answer?.presence?.series?.[0]?.current ?? null
	const stale =
		isPresenceStale(Date.parse(props.pin.asOf), props.now) ||
		answer?.presence?.stale === true
	const state = presenceStateProps(query, answer, current !== null)
	return (
		<PlayerCard title="Online now">
			<GameQueryState {...state} stale={stale}>
				<Figures
					items={[
						{
							label: "Online",
							value: figure(current, "number", 0, props.locale),
						},
						{
							label: "Measured",
							value: formatDateTime(props.pin.asOf, props.locale),
						},
					]}
				/>
			</GameQueryState>
		</PlayerCard>
	)
}
