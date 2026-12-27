import { GameQueryState } from "@/components/games/game-query-state"
import { TimeSeriesChart } from "@/components/panels/time-series-chart"
import {
	ChartPanel,
	FigureBar,
	type StatItem,
} from "@/components/games/minecraft/page-kit"

/** One server's line over the page range, with the previous period aligned bucket by bucket. */
export type ComparisonSeries = {
	name: string
	values: (number | null)[]
	previousValues: (number | null)[]
}

type ServerComparisonProps = {
	title: string
	size?: "main" | "default"
	/** The page's headline figures, shown across the top of the panel. */
	figures?: StatItem[]
	series: readonly ComparisonSeries[]
	/** Bucket starts in epoch seconds, shared by every series. */
	timestamps: readonly number[]
	/** Width of one bucket in seconds. */
	bucketSeconds: number
	/** Start and end of the page range in epoch seconds. */
	from: number
	to: number
	compare: boolean
	decimals: number
	locale: string
	/** The chart's first load is running. */
	pending: boolean
	error: unknown
	onRetry: () => void
	emptyMessage: string
	notices?: string[]
}

/**
 * A chart with one line per server, and each server's previous period when comparing. Figures are
 * never combined across servers.
 *
 * @param props the series, the range they cover and the chart state
 */
export function ServerComparison({
	title,
	size,
	figures,
	series,
	timestamps,
	bucketSeconds,
	from,
	to,
	compare,
	decimals,
	locale,
	pending,
	error,
	onRetry,
	emptyMessage,
	notices,
}: ServerComparisonProps) {
	const hasPoints = series.some((line) =>
		line.values.some((value) => value !== null)
	)
	const chartLines = series.flatMap((line) => {
		const current = { name: line.name, values: [...line.values] }
		if (!compare) {
			return [current]
		}
		return [
			current,
			{
				name: `${line.name} (previous period)`,
				previousOf: line.name,
				values: [...line.previousValues],
			},
		]
	})
	return (
		<ChartPanel
			title={title}
			size={size}
			figures={
				figures === undefined ? undefined : <FigureBar items={figures} />
			}
		>
			<GameQueryState
				layout="chart"
				pending={pending}
				error={error}
				onRetry={onRetry}
				empty={!hasPoints || timestamps.length === 0}
				emptyMessage={emptyMessage}
				notices={notices}
			>
				<TimeSeriesChart
					label={title}
					className="h-full w-full"
					areaFill="flat"
					timestamps={[...timestamps]}
					bucketSeconds={bucketSeconds}
					from={from}
					to={to}
					series={chartLines}
					yAxis={{ min: 0 }}
					legend="top"
					showSingleSeriesLegend
					format={{ id: "number", decimals }}
					locale={locale}
				/>
			</GameQueryState>
		</ChartPanel>
	)
}
