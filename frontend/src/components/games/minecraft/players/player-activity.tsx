import { useQuery } from "@tanstack/react-query"
import {
	CalendarDays,
	CalendarRange,
	Clock3,
	Layers,
	Timer,
	UserRound,
} from "lucide-react"
import { useState } from "react"
import { GameQueryState } from "@/components/games/game-query-state"
import { TimeSeriesChart } from "@/components/panels/time-series-chart"
import type { FormatId } from "@/lib/format/formats"
import { type CardQuery, cardQueryState } from "@/lib/queries/games/card-state"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import {
	dailyBucketSeconds,
	dailyTemplate,
	isBuilding,
	playerMetric,
	playerQuery,
	type PlayerMetric,
	type PlayerQueryTemplate,
	seriesValues,
	sessionTemplate,
	tableFigures,
} from "@/lib/queries/players/players"
import { formatChange } from "@/lib/panels/stat"
import type { TimeRange } from "@/lib/format/time-range"
import {
	ChartPanel,
	FigureBar,
	figure,
	ListPanel,
	processingMessage,
} from "@/components/games/minecraft/page-kit"

/** What every section of the Players page receives from the page. */
export type PlayerSectionProps = {
	projectId: string
	range: TimeRange
	/** The server the page is scoped to, or undefined for the whole network. */
	serverId: string | undefined
	/** The auto-refresh interval in milliseconds, or false when auto-refresh is off. */
	refetchInterval: number | false
	/** The project's actor kinds have loaded and enable players, so the sections may query. */
	ready: boolean
	/** The actor kinds query behind `ready`: a section that waits on it shows its failure. */
	kinds: CardQuery
	/** Set when the project does not enable players: every section shows it and loads nothing. */
	disabledMessage: string | undefined
	locale: string
}

/**
 * The query options every players section shares: it queries only once the project's actor kinds
 * have loaded and players are enabled, and it follows the page's auto-refresh.
 *
 * @param section the section's readiness and refresh state
 */
export function sectionQueryOptions(section: PlayerSectionProps) {
	return {
		enabled: section.ready && section.disabledMessage === undefined,
		refetchInterval: section.refetchInterval,
	}
}

/**
 * The loading and failure state of a players section's queries. The section waits on the actor
 * kinds, so a failed kinds query ends the loading state of every section that reads it.
 *
 * @param section the page's section props
 * @param queries the queries the section's card reads
 */
export function sectionQueryState(
	section: PlayerSectionProps,
	...queries: CardQuery[]
) {
	return cardQueryState([section.kinds, ...queries])
}

/** The daily player counts; they answer in one query shape. */
const activityMetrics = [
	playerMetric.dau,
	playerMetric.newActors,
	playerMetric.returningActors,
	playerMetric.wau,
	playerMetric.mau,
] as const

/** The daily playtime figures; a separate query shape from the counts. */
const playtimeMetrics = [
	playerMetric.connectedMs,
	playerMetric.activeMs,
] as const

/**
 * One tab of the trends panel. A count of distinct players per day cannot be summed over days
 * (one player counts on every day they play), so it reads as a daily average; new players and
 * playtime add up, so they read as a total.
 */
type Trend = {
	id: string
	label: string
	metric: PlayerMetric
	source: "activity" | "playtime"
	reduce: "average" | "total"
	format: FormatId
}

const trends: readonly Trend[] = [
	{
		id: "active",
		label: "Daily active",
		metric: playerMetric.dau,
		source: "activity",
		reduce: "average",
		format: "number",
	},
	{
		id: "new",
		label: "New players",
		metric: playerMetric.newActors,
		source: "activity",
		reduce: "total",
		format: "number",
	},
	{
		id: "returning",
		label: "Returning",
		metric: playerMetric.returningActors,
		source: "activity",
		reduce: "average",
		format: "number",
	},
	{
		id: "playtime",
		label: "Playtime",
		metric: playerMetric.connectedMs,
		source: "playtime",
		reduce: "total",
		format: "duration_ms",
	},
]

/**
 * The range figure of a daily series: its average or its total over the known days.
 *
 * @param values one point per day, null when unknown
 * @param reduce how the days combine
 */
function reduceSeries(
	values: readonly (number | null)[],
	reduce: Trend["reduce"]
): number | null {
	const known = values.filter((value): value is number => value !== null)
	if (known.length === 0) {
		return null
	}
	const total = known.reduce((sum, value) => sum + value, 0)
	return reduce === "total" ? total : total / known.length
}

/**
 * The values of one metric in a daily answer, empty until it loads.
 *
 * @param response the daily answer, if loaded
 * @param metric the metric to read
 */
function valuesOf(
	response: GameAnalyticsResponse | undefined,
	metric: PlayerMetric
): (number | null)[] {
	return response ? seriesValues(response, metric) : []
}

/**
 * A daily player query of the page, and the same query over the previous period while comparing.
 *
 * @param section the page's section props
 * @param template the query without its range
 * @param previousRange the range before the page range, or null when it has none
 * @param compare whether the previous period is shown
 */
function useDailyQueries(
	section: PlayerSectionProps,
	template: PlayerQueryTemplate,
	previousRange: TimeRange | null,
	compare: boolean
) {
	const enabled = section.ready && section.disabledMessage === undefined
	const current = useQuery({
		...playerQuery(section.projectId, template, section.range),
		enabled,
		refetchInterval: section.refetchInterval,
	})
	const previous = useQuery({
		...playerQuery(section.projectId, template, previousRange ?? section.range),
		enabled: enabled && compare && previousRange !== null,
	})
	return { current, previous }
}

/**
 * The page's lead panel: one tab per headline figure over the range, and the selected figure per
 * day under them. While comparing, each tab shows its change against the previous period and the
 * chart overlays it.
 *
 * @param props.section the page's section props
 * @param props.previousRange the range before the page range, or null when it has none
 * @param props.compare whether the previous period is shown
 */
export function PlayerTrends({
	section,
	previousRange,
	compare,
}: {
	section: PlayerSectionProps
	previousRange: TimeRange | null
	compare: boolean
}) {
	const [selectedId, setSelectedId] = useState(trends[0].id)
	const queries = {
		activity: useDailyQueries(
			section,
			dailyTemplate(activityMetrics, section.serverId),
			previousRange,
			compare
		),
		playtime: useDailyQueries(
			section,
			dailyTemplate(playtimeMetrics, section.serverId),
			previousRange,
			compare
		),
	}
	const selected = trends.find((trend) => trend.id === selectedId) ?? trends[0]
	const selectedQuery = queries[selected.source].current
	const selectedState = sectionQueryState(section, selectedQuery)
	const response = selectedQuery.data
	const values = valuesOf(response, selected.metric)
	const building = response !== undefined && isBuilding(response)
	const series = [
		{ name: selected.label, values },
		...(compare
			? [
					{
						name: `${selected.label} (previous period)`,
						previousOf: selected.label,
						values: valuesOf(
							queries[selected.source].previous.data,
							selected.metric
						),
					},
				]
			: []),
	]

	const figures = trends.map((trend) => {
		const query = queries[trend.source]
		const figureState = sectionQueryState(section, query.current)
		const figureFailed =
			section.disabledMessage === undefined && figureState.unavailable
		const current = reduceSeries(
			valuesOf(query.current.data, trend.metric),
			trend.reduce
		)
		const previous = reduceSeries(
			valuesOf(query.previous.data, trend.metric),
			trend.reduce
		)
		const change = compare ? formatChange(current, previous) : null
		return {
			id: trend.id,
			label: trend.label,
			value: figureFailed
				? "–"
				: figure(
						current,
						trend.format,
						trend.reduce === "average" ? 1 : 0,
						section.locale
					),
			detail: figureFailed
				? "Could not load."
				: change !== null
					? `${change} vs previous period`
					: trend.reduce === "average"
						? "Per day"
						: "In this range",
			pending: section.disabledMessage === undefined && figureState.pending,
			warn: figureFailed,
		}
	})

	return (
		<ChartPanel
			size="main"
			figures={
				<FigureBar
					items={figures}
					selectedId={selected.id}
					onSelect={setSelectedId}
				/>
			}
		>
			<GameQueryState
				layout="chart"
				pending={selectedState.pending}
				error={selectedState.error}
				onRetry={selectedState.onRetry}
				disabledMessage={section.disabledMessage}
				empty={building || !values.some((value) => value !== null)}
				emptyMessage={building ? processingMessage : undefined}
			>
				{response && (
					<TimeSeriesChart
						label={selected.label}
						className="h-full w-full"
						timestamps={[...(response.timestamps ?? [])]}
						bucketSeconds={dailyBucketSeconds}
						from={Date.parse(response.from) / 1000}
						to={Date.parse(response.to) / 1000}
						series={series}
						areaFill="flat"
						yAxis={selected.source === "activity" ? { min: 0 } : undefined}
						legend={compare ? "top" : "hidden"}
						format={{ id: selected.format, decimals: 0 }}
						locale={section.locale}
					/>
				)}
			</GameQueryState>
		</ChartPanel>
	)
}

/**
 * How engaged the players are: active players over the last week and month at the newest day,
 * and the range's sessions and their length.
 *
 * @param props the page's section props
 */
export function PlayerEngagement(props: PlayerSectionProps) {
	const enabled = props.ready && props.disabledMessage === undefined
	const daily = useQuery({
		...playerQuery(
			props.projectId,
			dailyTemplate(activityMetrics, props.serverId),
			props.range
		),
		enabled,
		refetchInterval: props.refetchInterval,
	})
	const sessions = useQuery({
		...playerQuery(
			props.projectId,
			sessionTemplate(
				[
					playerMetric.sessions,
					playerMetric.sessionsPerActor,
					playerMetric.avgSessionMs,
					playerMetric.medianSessionMs,
				],
				props.serverId
			),
			props.range
		),
		enabled,
		refetchInterval: props.refetchInterval,
	})
	const newest = (metric: PlayerMetric) =>
		valuesOf(daily.data, metric)
			.filter((value) => value !== null)
			.at(-1) ?? null
	const sessionFigures = tableFigures(sessions.data)
	const session = (metric: PlayerMetric) => sessionFigures.get(metric) ?? null
	const { locale } = props
	const items = [
		{
			label: "Monthly active",
			icon: CalendarDays,
			value: figure(newest(playerMetric.mau), "number", 0, locale),
		},
		{
			label: "Weekly active",
			icon: CalendarRange,
			value: figure(newest(playerMetric.wau), "number", 0, locale),
		},
		{
			label: "Sessions",
			icon: Layers,
			value: figure(session(playerMetric.sessions), "number", 0, locale),
		},
		{
			label: "Sessions per player",
			icon: UserRound,
			value: figure(
				session(playerMetric.sessionsPerActor),
				"number",
				1,
				locale
			),
		},
		{
			label: "Average session",
			icon: Clock3,
			value: figure(
				session(playerMetric.avgSessionMs),
				"duration_ms",
				0,
				locale
			),
		},
		{
			label: "Median session",
			icon: Timer,
			value: figure(
				session(playerMetric.medianSessionMs),
				"duration_ms",
				0,
				locale
			),
		},
	]
	const engagementState = sectionQueryState(props, daily, sessions)
	return (
		<ListPanel title="Engagement" className="h-full">
			<GameQueryState
				className="@container flex-1"
				pending={engagementState.pending}
				error={engagementState.error}
				onRetry={engagementState.onRetry}
				disabledMessage={props.disabledMessage}
				empty={false}
			>
				<dl className="grid flex-1 auto-rows-fr grid-cols-2 gap-x-5 @max-[17rem]:grid-cols-1">
					{items.map(({ label, value, icon: Icon }) => (
						<div
							key={label}
							className="flex min-w-0 flex-col justify-center gap-2 border-b py-4 last:border-b-0 @min-[17rem]:nth-last-2:border-b-0"
						>
							<dt className="flex items-center gap-2 text-[13px] text-muted-foreground">
								<Icon aria-hidden className="size-4 shrink-0" />
								{label}
							</dt>
							<dd className="text-2xl font-medium tracking-tight wrap-anywhere tabular-nums">
								{value}
							</dd>
						</div>
					))}
				</dl>
			</GameQueryState>
		</ListPanel>
	)
}
