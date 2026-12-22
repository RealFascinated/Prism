import { useServerQueries } from "./use-server-queries"
import { GameQueryState } from "@/components/game-query-state"
import { TimeSeriesChart } from "@/components/time-series-chart"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import { healthChartsOf } from "@/lib/queries/server-health"
import {
	serverAnalyticsQuery,
	serverGaugeSeriesTemplate,
} from "@/lib/queries/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers"
import { previousPeriodSeries } from "@/lib/previous-period"
import type { TimeRange } from "@/lib/time-range"
import { bucketSecondsOf } from "@/lib/network-stats"
import { ChartPanel, PanelGrid } from "./page-kit"

export type ServerHealthProps = {
	projectId: string
	server: MinecraftServer
	serverId: string
	range: TimeRange
	/** The period before `range`, overlaid on every line when comparing; null when it has none. */
	previousRange: TimeRange | null
	compare: boolean
	refetchInterval: number | false
	locale: string
}

/**
 * The values of a single-series answer, or none when the answer has not loaded.
 *
 * @param response the gauge's series answer
 */
function valuesOf(
	response: GameAnalyticsResponse | undefined
): (number | null)[] {
	return (response?.series?.[0]?.values ?? []).map((value) =>
		typeof value === "number" && Number.isFinite(value) ? value : null
	)
}

/**
 * The server's health charts over the page range: tick rate and tick time side by side on one
 * aligned time axis, then heap and the loaded world. Only backend servers report these; the page
 * leaves them out for a proxy. When comparing, every line gets a dashed overlay of the previous period.
 *
 * @param props the server, its range, the previous range and refresh interval
 */
export function ServerHealth(props: ServerHealthProps) {
	const charts = healthChartsOf(props.server.software)
	// Every line is its own query: one metric can be drawn with several aggregations.
	const lines = charts.flatMap((chart) => chart.lines)
	const comparing = props.compare && props.previousRange !== null
	const queries = useServerQueries({
		queries: lines.map((line) => ({
			...serverAnalyticsQuery(
				props.projectId,
				serverGaugeSeriesTemplate(
					props.serverId,
					line.metric,
					line.aggregation
				),
				props.range
			),
			refetchInterval: props.refetchInterval,
		})),
	})
	// A second hook call: its placeholder data is keyed by the same scopes as the current lines.
	const previousQueries = useServerQueries({
		queries: lines.map((line) => ({
			...serverAnalyticsQuery(
				props.projectId,
				serverGaugeSeriesTemplate(
					props.serverId,
					line.metric,
					line.aggregation
				),
				props.previousRange ?? props.range
			),
			enabled: comparing,
			refetchInterval: props.refetchInterval,
		})),
	})
	const timeline = queries.find((query) => query.data)?.data
	const timestamps = timeline?.timestamps ?? []
	const from = Date.parse(timeline?.from ?? "") / 1000
	const to = Date.parse(timeline?.to ?? "") / 1000
	const bucketSeconds = bucketSecondsOf(timestamps, from, to)
	const renderChart = (chart: (typeof charts)[number]) => {
		const lineIndexes = chart.lines.map((line) => lines.indexOf(line))
		const chartQueries = lineIndexes.map((index) => queries[index])
		const series = chart.lines.map((line, index) => ({
			name: line.name,
			values: valuesOf(chartQueries[index].data),
		}))
		// An overlay is added only once its previous line has loaded, so a pending or failed one never blocks the chart.
		const overlays = lineIndexes.flatMap((index, position) => {
			const previousData = previousQueries[index].data
			return comparing && previousData !== undefined
				? [
						previousPeriodSeries(
							chart.lines[position].name,
							valuesOf(previousData),
							timestamps.length
						),
					]
				: []
		})
		return (
			<ChartPanel key={chart.id} title={chart.title} className="h-full">
				<GameQueryState
					layout="chart"
					pending={chartQueries.some((query) => query.isPending)}
					error={chartQueries.find((query) => query.error)?.error}
					onRetry={() => chartQueries.forEach((query) => void query.refetch())}
					empty={
						!series.some((line) => line.values.some((value) => value !== null))
					}
					emptyMessage="No data in this range."
				>
					<TimeSeriesChart
						label={chart.title}
						className="h-full w-full"
						areaFill="flat"
						timestamps={timestamps}
						bucketSeconds={bucketSeconds}
						from={from}
						to={to}
						series={[...series, ...overlays]}
						legend={series.length + overlays.length > 1 ? "top" : "hidden"}
						yAxis={
							chart.id === "tps" || chart.id === "mspt" ? { min: 0 } : undefined
						}
						referenceLine={chart.referenceLine}
						format={{ id: chart.format, decimals: chart.decimals }}
						locale={props.locale}
					/>
				</GameQueryState>
			</ChartPanel>
		)
	}
	const tickCharts = charts.slice(0, 2)
	const rest = charts.slice(2)
	return (
		<div className="flex min-w-0 flex-col gap-4">
			<PanelGrid columns={2}>
				{tickCharts.map((chart) => renderChart(chart))}
			</PanelGrid>
			{rest.length > 0 && (
				<PanelGrid columns={2}>
					{rest.map((chart) => renderChart(chart))}
				</PanelGrid>
			)}
		</div>
	)
}
