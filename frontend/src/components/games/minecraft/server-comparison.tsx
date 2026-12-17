import { CompareToggle } from "@/components/compare-toggle"
import { GameQueryState } from "@/components/game-query-state"
import { SummaryTable, type SummaryRow } from "@/components/summary-table"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { formatValue } from "@/lib/formats"
import { summarizeSeries } from "@/lib/game-values"

/** One server's line over the page range, with the previous period aligned bucket by bucket. */
export type ComparisonSeries = {
	name: string
	values: (number | null)[]
	previousValues: (number | null)[]
}

type ServerComparisonProps = {
	series: readonly ComparisonSeries[]
	/** Bucket starts in epoch seconds, shared by every series. */
	timestamps: readonly number[]
	/** Width of one bucket in seconds. */
	bucketSeconds: number
	/** Start and end of the page range in epoch seconds. */
	from: number
	to: number
	compare: boolean
	onCompareChange: (compare: boolean) => void
	locale: string
	/** The section's first load is running. */
	pending: boolean
	error: unknown
	onRetry: () => void
	/** Plain-language notes: left-out servers, Folia's lowest region TPS. */
	notices: string[]
	/** The installed plugins cannot provide any of these series. */
	unavailablePlugin?: string
}

/**
 * The page's main chart of tick rate per server, the Compare toggle and the summary table beside
 * it. Each server keeps its own line; figures are never combined across servers.
 *
 * @param props the series, the range they cover and the section state
 */
export function ServerComparison({
	series,
	timestamps,
	bucketSeconds,
	from,
	to,
	compare,
	onCompareChange,
	locale,
	pending,
	error,
	onRetry,
	notices,
	unavailablePlugin,
}: ServerComparisonProps) {
	const hasPoints = series.some((line) =>
		line.values.some((value) => value !== null)
	)
	const summaryRows: SummaryRow[] = series.map((line) => ({
		label: line.name,
		summary: summarizeSeries(line.values, line.previousValues),
	}))
	const chartLines = series.flatMap((line) => {
		const current = { name: line.name, values: [...line.values] }
		if (!compare) {
			return [current]
		}
		return [
			current,
			{
				name: `${line.name} (previous period)`,
				values: [...line.previousValues],
			},
		]
	})
	return (
		<div className="flex flex-col gap-3">
			<CompareToggle compare={compare} onChange={onCompareChange} />
			<GameQueryState
				pending={pending}
				error={error}
				onRetry={onRetry}
				empty={!hasPoints || timestamps.length === 0}
				emptyMessage="No tick data for these servers in this range."
				unavailablePlugin={unavailablePlugin}
				notices={notices}
			>
				<div className="grid gap-4 xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
					<TimeSeriesChart
						className="h-72 w-full"
						timestamps={[...timestamps]}
						bucketSeconds={bucketSeconds}
						from={from}
						to={to}
						series={chartLines}
						legend="bottom"
						format={{ id: "number", decimals: 1 }}
						locale={locale}
					/>
					<div className="overflow-x-auto">
						<SummaryTable
							label="Server"
							rows={summaryRows}
							formatValue={(value) => formatValue(value, "number", 1, locale)}
						/>
					</div>
				</div>
			</GameQueryState>
		</div>
	)
}
