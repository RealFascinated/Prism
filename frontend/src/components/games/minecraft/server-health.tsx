import { useQueries } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import { TimeSeriesChart } from "@/components/time-series-chart"
import type { FormatId } from "@/lib/formats"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import {
	serverAnalyticsQuery,
	serverGauge,
	serverGaugeSeriesTemplate,
	serverMetric,
	type ServerAggregation,
	tickMetricOf,
} from "@/lib/queries/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers"
import type { TimeRange } from "@/lib/time-range"
import { bucketSecondsOf } from "@/lib/network-stats"
import { ChartPanel, PanelGrid } from "./page-kit"

/** One line of a health chart: a metric reduced by an aggregation per bucket. */
type HealthLine = {
	name: string
	metric: string
	aggregation: ServerAggregation
}

/** One health chart: the lines it draws. */
type HealthChart = {
	title: string
	lines: HealthLine[]
	format: FormatId
	decimals: number
}

export type ServerHealthProps = {
	projectId: string
	server: MinecraftServer
	serverId: string
	range: TimeRange
	refetchInterval: number | false
	locale: string
}

/**
 * The health charts of a server. Folia's tick gauge is its lowest region TPS, since it has no
 * global TPS. The MSPT chart draws the median, 95th percentile and highest tick of each bucket.
 *
 * @param software the software the server registered with
 */
export function healthChartsOf(software: string | undefined): HealthChart[] {
	return [
		{
			title: software === "folia" ? "Lowest region TPS" : "TPS",
			lines: [
				{
					name: "TPS",
					metric: tickMetricOf(software) ?? serverMetric.tps,
					aggregation: "avg",
				},
			],
			format: "number",
			decimals: 1,
		},
		{
			title: "MSPT",
			lines: [
				{ name: "p50", metric: serverMetric.mspt, aggregation: "p50" },
				{ name: "p95", metric: serverMetric.mspt, aggregation: "p95" },
				{ name: "Max", metric: serverMetric.mspt, aggregation: "max" },
			],
			format: "number",
			decimals: 1,
		},
		{
			title: "Heap used",
			lines: [
				{
					name: "Heap used",
					metric: serverGauge.heapUsedBytes,
					aggregation: "avg",
				},
			],
			format: "bytes",
			decimals: 1,
		},
		{
			title: "Chunks and entities",
			lines: [
				{
					name: "Loaded chunks",
					metric: serverGauge.loadedChunks,
					aggregation: "avg",
				},
				{ name: "Entities", metric: serverGauge.entities, aggregation: "avg" },
			],
			format: "number",
			decimals: 0,
		},
	]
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
 * The server's health charts over the page range: tick rate, tick time, heap and the loaded world.
 * Only backend servers report these; the page leaves them out for a proxy.
 *
 * @param props the server, its range and refresh interval
 */
export function ServerHealth(props: ServerHealthProps) {
	const charts = healthChartsOf(props.server.software)
	// Every line is its own query: one metric can be drawn with several aggregations.
	const lines = charts.flatMap((chart) => chart.lines)
	const queries = useQueries({
		queries: lines.map((line) => ({
			...serverAnalyticsQuery(
				props.projectId,
				serverGaugeSeriesTemplate(props.serverId, line.metric, line.aggregation),
				props.range
			),
			refetchInterval: props.refetchInterval,
		})),
	})
	return (
		<PanelGrid columns={2}>
			{charts.map((chart) => {
				const chartQueries = chart.lines.map(
					(line) => queries[lines.indexOf(line)]
				)
				const timestamps =
					chartQueries.find((query) => query.data)?.data?.timestamps ?? []
				const series = chart.lines.map((line, index) => ({
					name: line.name,
					values: valuesOf(chartQueries[index].data),
				}))
				const from = Date.parse(chartQueries[0].data?.from ?? "") / 1000
				const to = Date.parse(chartQueries[0].data?.to ?? "") / 1000
				return (
					<ChartPanel key={chart.title} title={chart.title}>
						<GameQueryState
							layout="chart"
							pending={chartQueries.some((query) => query.isPending)}
							error={chartQueries.find((query) => query.error)?.error}
							onRetry={() =>
								chartQueries.forEach((query) => void query.refetch())
							}
							empty={
								!series.some((line) =>
									line.values.some((value) => value !== null)
								)
							}
							emptyMessage="No data in this range."
						>
							<TimeSeriesChart
								className="h-full w-full"
								areaFill="flat"
								timestamps={timestamps}
								bucketSeconds={bucketSecondsOf(timestamps, from, to)}
								from={from}
								to={to}
								series={series}
								legend={series.length > 1 ? "top" : "hidden"}
								format={{ id: chart.format, decimals: chart.decimals }}
								locale={props.locale}
							/>
						</GameQueryState>
					</ChartPanel>
				)
			})}
		</PanelGrid>
	)
}
