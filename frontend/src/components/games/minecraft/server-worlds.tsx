import { useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { GameQueryState } from "@/components/game-query-state"
import { OptionSelect } from "@/components/option-select"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { humanize } from "@/lib/display"
import { bucketSecondsOf } from "@/lib/network-stats"
import {
	dailyChanges,
	worldChartQuery,
	worldCharts,
	type WorldChart,
} from "@/lib/queries/server-health"
import type { TimeRange } from "@/lib/time-range"
import { ChartPanel, PanelGrid, SectionHeading } from "./page-kit"

type ServerWorldsProps = {
	projectId: string
	serverId: string
	range: TimeRange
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

function WorldTrend({
	projectId,
	serverId,
	range,
	refetchInterval,
	locale,
	chart,
}: ServerWorldsProps & { chart: WorldChart }) {
	const query = useQuery({
		...worldChartQuery(projectId, serverId, range, chart),
		refetchInterval,
	})
	const [selection, setSelection] = useState("top")
	const mobs = chart.groupBy === "type"
	const response = query.data
	const rawTimestamps = response?.timestamps ?? []
	// The daily disk query asks for one earlier day so every shown day has a baseline to compare with.
	const timestamps = chart.dailyChange ? rawTimestamps.slice(1) : rawTimestamps
	const responseFrom = Date.parse(response?.from ?? "") / 1000
	const from = chart.dailyChange ? responseFrom + 86_400 : responseFrom
	const to = Date.parse(response?.to ?? "") / 1000
	const lines = (response?.series ?? []).flatMap(({ group, values }) => {
		const key = group[chart.groupBy]
		const displayValues = chart.dailyChange
			? dailyChanges(values).slice(1)
			: values
		if (!key || !displayValues.some(Number.isFinite)) {
			return []
		}
		return [{ key, name: mobs ? humanize(key) : key, values: displayValues }]
	})
	const filterable = mobs && lines.length > 5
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
						value !== null && Number.isFinite(value)
							? Math.max(peak, value)
							: peak,
					0
				),
			}))
			.sort((left, right) => right.peak - left.peak)
			.slice(0, 5)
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
							top: "Top 5 by peak",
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
					className="h-full w-full"
					type={chart.dailyChange ? "bar" : "line"}
					areaFill="flat"
					timestamps={timestamps}
					bucketSeconds={bucketSecondsOf(timestamps, from, to)}
					from={from}
					to={to}
					series={series}
					legend="top"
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
