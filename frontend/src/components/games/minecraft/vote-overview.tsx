import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { dailyBucketSeconds } from "@/lib/queries/players"
import {
	voteDailyQuery,
	voteMetric,
	voteSeriesValues,
	voteSummaryOf,
	voteSummaryQuery,
} from "@/lib/queries/votes"
import type { TimeRange } from "@/lib/time-range"
import { ChartPanel, FigureBar, type StatItem, figure } from "./page-kit"

export type VoteOverviewProps = {
	projectId: string
	range: TimeRange
	previousRange: TimeRange | null
	serverId: string | undefined
	site: string | undefined
	compare: boolean
	refetchInterval: number | false
	locale: string
	title?: string
	size?: "main" | "default"
}

/**
 * The votes overview: the range's headline vote totals over the daily votes and voters chart,
 * with the previous period overlaid when comparing. A range with no votes shows its empty state
 * under the figures.
 *
 * @param props the page scope, refresh state and display options
 */
export function VoteOverviewCard({
	projectId,
	range,
	previousRange,
	serverId,
	site,
	compare,
	refetchInterval,
	locale,
	title = "Votes by day",
	size = "main",
}: VoteOverviewProps) {
	const summaryQuery = useQuery({
		...voteSummaryQuery(projectId, range, serverId, site),
		refetchInterval,
	})
	const dailyQuery = useQuery({
		...voteDailyQuery(projectId, range, serverId, site),
		refetchInterval,
	})
	const previousDailyQuery = useQuery({
		...voteDailyQuery(projectId, previousRange ?? range, serverId, site),
		enabled: compare && previousRange !== null,
	})
	const summary =
		summaryQuery.data === undefined ? null : voteSummaryOf(summaryQuery.data)
	const figures: StatItem[] = [
		{
			label: "Votes",
			value: figure(summary?.votes ?? null, "number", 0, locale),
			pending: summaryQuery.isPending,
		},
		{
			label: "Voters",
			value: figure(summary?.voters ?? null, "number", 0, locale),
			pending: summaryQuery.isPending,
		},
		{
			label: "Votes per voter",
			value: figure(summary?.votesPerVoter ?? null, "number", 1, locale),
			pending: summaryQuery.isPending,
		},
	]
	const daily = dailyQuery.data
	const timestamps = daily?.timestamps ?? []
	const votesValues = daily ? voteSeriesValues(daily, voteMetric.votes) : []
	const votersValues = daily ? voteSeriesValues(daily, voteMetric.voters) : []
	const previous = previousDailyQuery.data
	const previousValues = (
		metric: (typeof voteMetric)[keyof typeof voteMetric]
	) => {
		const values = previous ? voteSeriesValues(previous, metric) : []
		return Array.from(
			{ length: timestamps.length },
			(_, bucket) => values[bucket] ?? null
		)
	}
	const hasDailyValues =
		votesValues.some((value) => value !== null && value > 0) ||
		votersValues.some((value) => value !== null && value > 0)
	const chartSeries = [
		{ name: "Votes", values: votesValues },
		{ name: "Voters", values: votersValues },
		...(compare && previousRange !== null
			? [
					{
						name: "Votes (previous period)",
						previousOf: "Votes",
						values: previousValues(voteMetric.votes),
					},
					{
						name: "Voters (previous period)",
						previousOf: "Voters",
						values: previousValues(voteMetric.voters),
					},
				]
			: []),
	]
	return (
		<ChartPanel
			size={size}
			title={title}
			figures={<FigureBar items={figures} />}
		>
			<GameQueryState
				layout="chart"
				pending={dailyQuery.isPending}
				error={dailyQuery.error}
				onRetry={() => void dailyQuery.refetch()}
				empty={!hasDailyValues}
				emptyMessage="No votes in this range."
			>
				{daily !== undefined && hasDailyValues && (
					<TimeSeriesChart
						label="Votes and voters"
						className="h-full w-full"
						timestamps={[...timestamps]}
						bucketSeconds={dailyBucketSeconds}
						from={Date.parse(daily.from) / 1000}
						to={Date.parse(daily.to) / 1000}
						series={chartSeries}
						areaFill="flat"
						legend="top"
						format={{ id: "number", decimals: 0 }}
						locale={locale}
					/>
				)}
			</GameQueryState>
		</ChartPanel>
	)
}
