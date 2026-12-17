import { useQuery } from "@tanstack/react-query"
import { CompareToggle } from "@/components/compare-toggle"
import { GameQueryState } from "@/components/game-query-state"
import { SummaryTable, type SummaryRow } from "@/components/summary-table"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { formatValue } from "@/lib/formats"
import { formatDateTime } from "@/lib/format"
import { summarizeSeries } from "@/lib/game-values"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import { presenceQuery, type PresencePin } from "@/lib/queries/network"
import { playerScope } from "@/lib/queries/players"
import { bucketSecondsOf } from "@/lib/network-stats"
import type { TimeRange } from "@/lib/time-range"
import { Figures, PlayerCard, figure } from "./player-activity"
import { presenceStateProps } from "./network-stats"

/** The props of the online chart card: the page's presence series and its pin. */
export type OnlineChartProps = {
	projectId: string
	serverId: string | undefined
	pin: PresencePin
	/** The page's presence series for the range, which holds the chart's bucket values. */
	answer: GameAnalyticsResponse | undefined
	query: {
		isPending: boolean
		error: unknown
		refetch: () => unknown
	}
	range: TimeRange
	/** The period before `range`, read for the comparison overlay; null when it has none. */
	previousRange: TimeRange | null
	compare: boolean
	onCompareChange: (next: boolean) => void
	refetchInterval: number | false
	locale: string
}

/**
 * The Players online card: concurrent players per bucket as bars, the peak with its exact time,
 * and a summary table. Buckets the history does not cover are left empty and flagged, never drawn
 * as zero.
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
	const series = presence?.series?.[0]
	const timestamps = presence?.timestamps ?? []
	// The backend leaves a bucket null when it is not covered; the generated type omits that.
	const ccu: (number | null)[] = series?.ccu ?? []
	const previousCcu: (number | null)[] =
		previous.data?.presence?.series?.[0]?.ccu ?? []
	const overlay =
		props.compare && previousCcu.length === ccu.length ? previousCcu : undefined
	const incomplete = ccu.some((value) => value === null)
	const summary = summarizeSeries(ccu, overlay ?? [])
	const rows: SummaryRow[] = [
		{
			label: "Players",
			summary: {
				...summary,
				now: series?.current ?? null,
				peak: series?.peak ?? null,
			},
		},
	]
	const state = presenceStateProps(props.query, props.answer, ccu.length > 0)
	const fromMilliseconds = Date.parse(props.answer?.from ?? props.pin.asOf)
	const toMilliseconds = Date.parse(props.answer?.to ?? props.pin.asOf)
	const chartSeries = [
		{ name: "Online", values: ccu },
		...(overlay === undefined
			? []
			: [{ name: "Previous period", values: overlay }]),
	]
	return (
		<PlayerCard title="Players online">
			<CompareToggle compare={props.compare} onChange={props.onCompareChange} />
			<GameQueryState
				{...state}
				notices={[
					...state.notices,
					...(incomplete ? ["Part of this range has no data yet."] : []),
				]}
			>
				<div className="grid gap-4 xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
					<TimeSeriesChart
						className="h-72 w-full"
						type="bar"
						timestamps={timestamps.map((milliseconds) => milliseconds / 1000)}
						bucketSeconds={bucketSecondsOf(
							timestamps,
							fromMilliseconds,
							toMilliseconds
						)}
						from={fromMilliseconds / 1000}
						to={toMilliseconds / 1000}
						series={chartSeries}
						legend="bottom"
						format={{ id: "number", decimals: 0 }}
						locale={props.locale}
					/>
					<div className="flex flex-col gap-4">
						<Figures
							items={[
								{
									label: "Peak in range",
									value:
										typeof series?.peak_time !== "number" ||
										typeof series.peak !== "number"
											? figure(null, "number", 0, props.locale)
											: `${figure(series.peak, "number", 0, props.locale)} · ${formatDateTime(series.peak_time, props.locale)}`,
								},
							]}
						/>
						<div className="overflow-x-auto">
							<SummaryTable
								label="Players"
								rows={rows}
								formatValue={(value) =>
									formatValue(value, "number", 0, props.locale)
								}
							/>
						</div>
					</div>
				</div>
			</GameQueryState>
		</PlayerCard>
	)
}
