import { useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { GameQueryState } from "@/components/games/game-query-state"
import { OptionSelect } from "@/components/shared/option-select"
import { TimeSeriesChart } from "@/components/panels/time-series-chart"
import { humanize } from "@/lib/panels/display"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import { bucketSecondsOf } from "@/lib/games/network-stats"
import {
	worldChartQuery,
	worldCharts,
	type WorldChart,
} from "@/lib/queries/servers/server-health"
import {
	previousPeriodSeries,
	previousPeriodTotal,
	type PreviousPeriodSeries,
} from "@/lib/format/previous-period"
import type { TimeRange } from "@/lib/format/time-range"
import {
	ChartPanel,
	PanelGrid,
	SectionHeading,
} from "@/components/games/minecraft/page-kit"

/** How many mob types the Mobs chart draws when it is not filtered to one type. */
const mobTopCount = 15

type ServerWorldsProps = {
	projectId: string
	serverId: string
	range: TimeRange
	/** The period before `range`, overlaid when comparing; null when it has none. */
	previousRange: TimeRange | null
	compare: boolean
	refetchInterval: number | false
	locale: string
}

export function ServerWorlds(props: ServerWorldsProps) {
	return (
		<>
			<SectionHeading title="Worlds" />
			<PanelGrid columns={2}>
				{worldCharts.map((chart) => (
					<WorldTrend key={chart.metric} {...props} chart={chart} />
				))}
			</PanelGrid>
		</>
	)
}

/**
 * The drawable lines of a world chart's answer: one per world or mob type, skipping groups with
 * no finite value.
 *
 * @param response the chart's answer, or none while it loads
 * @param chart the chart whose grouping keys the lines
 */
function worldLinesOf(
	response: GameAnalyticsResponse | undefined,
	chart: WorldChart
) {
	const mobs = chart.groupBy === "type"
	return (response?.series ?? []).flatMap(({ group, values }) => {
		const key = group[chart.groupBy]
		if (!key || !values.some(Number.isFinite)) {
			return []
		}
		return [{ key, name: mobs ? humanize(key) : key, values }]
	})
}

function WorldTrend({
	projectId,
	serverId,
	range,
	previousRange,
	compare,
	refetchInterval,
	locale,
	chart,
}: ServerWorldsProps & { chart: WorldChart }) {
	const comparing = compare && previousRange !== null
	const query = useQuery({
		...worldChartQuery(projectId, serverId, range, chart),
		refetchInterval,
	})
	const previousQuery = useQuery({
		...worldChartQuery(projectId, serverId, previousRange ?? range, chart),
		enabled: comparing,
		refetchInterval,
	})
	const [selection, setSelection] = useState("top")
	const mobs = chart.groupBy === "type"
	const response = query.data
	const timestamps = response?.timestamps ?? []
	const from = Date.parse(response?.from ?? "") / 1000
	const to = Date.parse(response?.to ?? "") / 1000
	const lines = worldLinesOf(response, chart)
	const filterable = mobs && lines.length > mobTopCount
	const selected = filterable && lines.find((line) => line.key === selection)
	let series = lines
	if (selected) {
		series = [selected]
	} else if (filterable) {
		series = lines
			.map((line) => ({
				...line,
				peak: line.values.reduce<number>(
					(peak, value) =>
						Number.isFinite(value) ? Math.max(peak, value) : peak,
					0
				),
			}))
			.sort((left, right) => right.peak - left.peak)
			.slice(0, mobTopCount)
	}
	// Overlays are added only once the previous answer has loaded, so they never block the chart.
	const overlays: PreviousPeriodSeries[] = []
	if (comparing && previousQuery.data !== undefined) {
		const previousLines = worldLinesOf(previousQuery.data, chart)
		if (chart.dailyChange) {
			overlays.push(
				previousPeriodTotal(
					previousLines.map((line) => line.values),
					timestamps.length
				)
			)
		} else {
			for (const line of series) {
				const previousLine = previousLines.find(
					(candidate) => candidate.key === line.key
				)
				overlays.push(
					previousPeriodSeries(
						line.name,
						previousLine?.values ?? [],
						timestamps.length
					)
				)
			}
		}
	}
	return (
		<ChartPanel
			title={chart.title}
			action={
				filterable && (
					<OptionSelect
						aria-label="Mob type"
						size="sm"
						value={selected ? selected.key : "top"}
						onValueChange={setSelection}
						options={{
							top: `Top ${mobTopCount} by peak`,
							...Object.fromEntries(lines.map((line) => [line.key, line.name])),
						}}
					/>
				)
			}
		>
			<GameQueryState
				layout="chart"
				pending={query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				empty={!timestamps.length || !series.length}
			>
				<TimeSeriesChart
					label={chart.title}
					className="h-full w-full"
					type={chart.dailyChange ? "bar" : "line"}
					areaFill="flat"
					timestamps={timestamps}
					bucketSeconds={bucketSecondsOf(timestamps, from, to)}
					from={from}
					to={to}
					series={[...series, ...overlays]}
					legend="top"
					showSingleSeriesLegend
					yAxis={chart.dailyChange ? undefined : { min: 0 }}
					format={
						chart.dailyChange
							? { id: "bytes", decimals: 1 }
							: { id: "number", decimals: 0 }
					}
					locale={locale}
				/>
			</GameQueryState>
		</ChartPanel>
	)
}
