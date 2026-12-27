import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/games/game-query-state"
import { TimeSeriesChart } from "@/components/panels/time-series-chart"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import { presenceQuery, type PresencePin } from "@/lib/queries/servers/network"
import { playerScope } from "@/lib/queries/players/players"
import { bucketSecondsOf } from "@/lib/games/network-stats"
import type { TimeRange } from "@/lib/format/time-range"
import {
	ChartPanel,
	FigureBar,
	type StatItem,
} from "@/components/games/minecraft/page-kit"
import {
	presenceStateProps,
	type PresenceQueryState,
} from "@/components/games/minecraft/network/network-stats"

export type OnlineChartProps = {
	projectId: string
	serverId: string | undefined
	pin: PresencePin
	/** The page's presence series for the range, which holds the chart's bucket values. */
	answer: GameAnalyticsResponse | undefined
	query: PresenceQueryState
	range: TimeRange
	/** The period before `range`, read for the comparison overlay; null when it has none. */
	previousRange: TimeRange | null
	compare: boolean
	refetchInterval: number | false
	locale: string
	/** The page's headline figures, shown across the top of the panel. */
	figures?: StatItem[]
}

/**
 * The Players online chart: concurrent players per bucket, with the previous period overlaid when
 * comparing. Buckets the history does not cover are left empty and flagged, never drawn as zero.
 *
 * @param props the chart's answer, range and comparison state
 */
export function OnlineChartCard(props: OnlineChartProps) {
	const previous = useQuery({
		...presenceQuery(props.projectId, {
			template: playerScope(props.serverId),
			range: props.previousRange ?? props.range,
			presence: { measure: "presence_series" },
			interval: "auto",
			pin: props.pin,
		}),
		enabled: props.compare && props.previousRange !== null,
		refetchInterval: props.refetchInterval,
	})
	const presence = props.answer?.presence
	const timestamps = presence?.timestamps ?? []
	const ccu = presence?.series?.[0]?.ccu ?? []
	const previousCcu = previous.data?.presence?.series?.[0]?.ccu ?? []
	const overlay =
		props.compare && previousCcu.length === ccu.length ? previousCcu : undefined
	const state = presenceStateProps(props.query, props.answer, ccu.length > 0)
	const fromMilliseconds = Date.parse(props.answer?.from ?? props.pin.asOf)
	const toMilliseconds = Date.parse(props.answer?.to ?? props.pin.asOf)
	const timestampSeconds = timestamps.map((milliseconds) => milliseconds / 1000)
	return (
		<ChartPanel
			title="Players online"
			size="main"
			figures={
				props.figures === undefined ? undefined : (
					<FigureBar items={props.figures} />
				)
			}
		>
			<GameQueryState {...state} layout="chart">
				<TimeSeriesChart
					label="Players online"
					className="h-full w-full"
					areaFill="flat"
					yAxis={{ min: 0 }}
					timestamps={timestampSeconds}
					bucketSeconds={bucketSecondsOf(
						timestampSeconds,
						fromMilliseconds / 1000,
						toMilliseconds / 1000
					)}
					from={fromMilliseconds / 1000}
					to={toMilliseconds / 1000}
					series={[
						{ name: "Online", values: ccu },
						...(overlay === undefined
							? []
							: [
									{
										name: "Online (previous period)",
										previousOf: "Online",
										values: overlay,
									},
								]),
					]}
					legend={overlay === undefined ? "hidden" : "top"}
					format={{ id: "number", decimals: 0 }}
					locale={props.locale}
				/>
			</GameQueryState>
		</ChartPanel>
	)
}
