import { useQuery } from "@tanstack/react-query"
import type { ReactNode } from "react"
import { CompareToggle } from "@/components/compare-toggle"
import { GameQueryState } from "@/components/game-query-state"
import { SummaryTable, type SummaryRow } from "@/components/summary-table"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import { type FormatId, formatValue } from "@/lib/formats"
import { summarizeSeries } from "@/lib/game-values"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import {
	cohortTemplate,
	dailyBucketSeconds,
	dailyTemplate,
	isBuilding,
	numberOrNull,
	partialHistoryNotice,
	playerMetric,
	playerQuery,
	retentionFigure,
	type PlayerMetric,
	seriesValues,
	sessionTemplate,
	tableFigures,
} from "@/lib/queries/players"
import type { TimeRange } from "@/lib/time-range"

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
	/** Set when the project does not enable players: every section shows it and loads nothing. */
	disabledMessage: string | undefined
	locale: string
}

/** The daily metrics of the main chart and the New and returning card. */
const activityMetrics = [
	playerMetric.dau,
	playerMetric.newActors,
	playerMetric.returningActors,
] as const

type SectionQuery = {
	isPending: boolean
	error: unknown
	refetch: () => unknown
}

/**
 * The state props a section passes to its GameQueryState: loading, error with retry, the disabled
 * kind, a building history, and the partial-history notice.
 *
 * @param props the page's section props
 * @param query the section's query
 * @param response the section's answer, once it has loaded
 * @param hasData whether the answer holds at least one figure
 */
function sectionStateOf(
	props: PlayerSectionProps,
	query: SectionQuery,
	response: GameAnalyticsResponse | undefined,
	hasData: boolean
) {
	const building = response !== undefined && isBuilding(response)
	const notice =
		response === undefined ? undefined : partialHistoryNotice(response)
	return {
		pending: !props.ready || query.isPending,
		error: query.error,
		onRetry: () => void query.refetch(),
		disabledMessage: props.disabledMessage,
		empty: building || !hasData,
		emptyMessage: building ? "History is still building." : undefined,
		notices: notice === undefined ? [] : [notice],
	}
}

/**
 * The figure list of a section: a label and its formatted value. Unknown figures show as a dash.
 *
 * @param props.items the labels and their formatted values
 */
export function Figures({
	items,
}: {
	items: { label: string; value: string }[]
}) {
	return (
		<dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-6 gap-y-3 text-sm">
			{items.map((item) => (
				<div key={item.label} className="contents">
					<dt className="text-muted-foreground">{item.label}</dt>
					<dd className="text-right font-medium tabular-nums">{item.value}</dd>
				</div>
			))}
		</dl>
	)
}

/**
 * Formats a figure, or a dash when it is unknown.
 *
 * @param value the figure, or null when unknown
 * @param format the format the figure uses
 * @param decimals the decimals to show
 * @param locale the page locale
 */
export function figure(
	value: number | null,
	format: FormatId,
	decimals: number,
	locale: string
): string {
	return value === null ? "–" : formatValue(value, format, decimals, locale)
}

/**
 * A titled card of the Players page.
 *
 * @param props.title the card title
 * @param props.children the card content
 */
export function PlayerCard({
	title,
	children,
}: {
	title: string
	children: ReactNode
}) {
	return (
		<Card>
			<CardHeader>
				<CardTitle>{title}</CardTitle>
			</CardHeader>
			<CardContent>{children}</CardContent>
		</Card>
	)
}

/**
 * The Players card: daily, weekly and monthly active players and stickiness, each at the newest
 * day of the range.
 *
 * @param props the page's section props
 */
export function PlayersCard(props: PlayerSectionProps) {
	const query = useQuery({
		...playerQuery(
			props.projectId,
			dailyTemplate(
				[
					playerMetric.dau,
					playerMetric.wau,
					playerMetric.mau,
					playerMetric.stickiness,
				],
				props.serverId
			),
			props.range
		),
		enabled: props.ready && props.disabledMessage === undefined,
		refetchInterval: props.refetchInterval,
	})
	const response = query.data
	const newest = (metric: PlayerMetric) =>
		summarizeSeries(response ? seriesValues(response, metric) : []).now
	const hasData = newest(playerMetric.dau) !== null
	return (
		<PlayerCard title="Players">
			<GameQueryState {...sectionStateOf(props, query, response, hasData)}>
				<Figures
					items={[
						{
							label: "Daily active",
							value: figure(
								newest(playerMetric.dau),
								"number",
								0,
								props.locale
							),
						},
						{
							label: "Weekly active",
							value: figure(
								newest(playerMetric.wau),
								"number",
								0,
								props.locale
							),
						},
						{
							label: "Monthly active",
							value: figure(
								newest(playerMetric.mau),
								"number",
								0,
								props.locale
							),
						},
						{
							label: "Stickiness",
							value: figure(
								newest(playerMetric.stickiness),
								"percent_unit",
								1,
								props.locale
							),
						},
					]}
				/>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * The New and returning card: the newest day's new and returning players.
 *
 * @param props the page's section props
 */
export function NewAndReturningCard(props: PlayerSectionProps) {
	const query = useQuery({
		...playerQuery(
			props.projectId,
			dailyTemplate(activityMetrics, props.serverId),
			props.range
		),
		enabled: props.ready && props.disabledMessage === undefined,
		refetchInterval: props.refetchInterval,
	})
	const response = query.data
	const newest = (metric: PlayerMetric) =>
		summarizeSeries(response ? seriesValues(response, metric) : []).now
	const hasData =
		newest(playerMetric.newActors) !== null ||
		newest(playerMetric.returningActors) !== null
	return (
		<PlayerCard title="New and returning">
			<GameQueryState {...sectionStateOf(props, query, response, hasData)}>
				<Figures
					items={[
						{
							label: "New",
							value: figure(
								newest(playerMetric.newActors),
								"number",
								0,
								props.locale
							),
						},
						{
							label: "Returning",
							value: figure(
								newest(playerMetric.returningActors),
								"number",
								0,
								props.locale
							),
						},
					]}
				/>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * The Sessions card: the range's session count, sessions per player and session length.
 *
 * @param props the page's section props
 */
export function SessionsCard(props: PlayerSectionProps) {
	const query = useQuery({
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
		enabled: props.ready && props.disabledMessage === undefined,
		refetchInterval: props.refetchInterval,
	})
	const response = query.data
	const figures = response
		? tableFigures(response)
		: new Map<string, number | null>()
	const hasData = [...figures.values()].some((value) => value !== null)
	return (
		<PlayerCard title="Sessions">
			<GameQueryState {...sectionStateOf(props, query, response, hasData)}>
				<Figures
					items={[
						{
							label: "Sessions",
							value: figure(
								figures.get(playerMetric.sessions) ?? null,
								"number",
								0,
								props.locale
							),
						},
						{
							label: "Sessions per player",
							value: figure(
								figures.get(playerMetric.sessionsPerActor) ?? null,
								"number",
								2,
								props.locale
							),
						},
						{
							label: "Average length",
							value: figure(
								figures.get(playerMetric.avgSessionMs) ?? null,
								"duration_ms",
								0,
								props.locale
							),
						},
						{
							label: "Median length",
							value: figure(
								figures.get(playerMetric.medianSessionMs) ?? null,
								"duration_ms",
								0,
								props.locale
							),
						},
					]}
				/>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * The Playtime card: connected time per day and, when the Paper plugin reports activity, active
 * time. Without that activity active time is unavailable and the card says which plugin provides it.
 *
 * @param props the page's section props
 */
export function PlaytimeCard(props: PlayerSectionProps) {
	const query = useQuery({
		...playerQuery(
			props.projectId,
			dailyTemplate(
				[playerMetric.connectedMs, playerMetric.activeMs],
				props.serverId
			),
			props.range
		),
		enabled: props.ready && props.disabledMessage === undefined,
		refetchInterval: props.refetchInterval,
	})
	const response = query.data
	const connected = response
		? seriesValues(response, playerMetric.connectedMs)
		: []
	const active = response ? seriesValues(response, playerMetric.activeMs) : []
	const activeAvailable = active.some((value) => value !== null)
	const rows: SummaryRow[] = [
		{ label: "Connected", summary: summarizeSeries(connected) },
	]
	if (activeAvailable) {
		rows.push({ label: "Active", summary: summarizeSeries(active) })
	}
	const hasData = connected.some((value) => value !== null)
	return (
		<PlayerCard title="Playtime">
			<GameQueryState {...sectionStateOf(props, query, response, hasData)}>
				<div className="flex flex-col gap-3">
					<SummaryTable
						label="Playtime"
						rows={rows}
						formatValue={(value) =>
							formatValue(value, "duration_ms", 0, props.locale)
						}
					/>
					{!activeAvailable && (
						<p className="text-sm text-muted-foreground">
							Active time needs the Paper plugin.
						</p>
					)}
				</div>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * The Day 7 retention card: players first seen in the range and how many came back by day 7. A
 * cohort whose day 7 has not passed is pending, never 0%.
 *
 * @param props the page's section props
 */
export function RetentionCard(props: PlayerSectionProps) {
	const query = useQuery({
		...playerQuery(
			props.projectId,
			cohortTemplate(props.serverId),
			props.range
		),
		enabled: props.ready && props.disabledMessage === undefined,
		refetchInterval: props.refetchInterval,
	})
	const response = query.data
	const figures = response
		? tableFigures(response)
		: new Map<string, number | null>()
	const cohortSize = numberOrNull(figures.get(playerMetric.cohortSize) ?? null)
	const retained = numberOrNull(
		figures.get(playerMetric.retainedActors) ?? null
	)
	const retention = retentionFigure({
		cohortSize,
		retention: numberOrNull(figures.get(playerMetric.retention) ?? null),
		immatureCohorts: numberOrNull(figures.get("immature_cohorts") ?? null),
	})
	const retentionText =
		retention.state === "value"
			? formatValue(retention.value, "percent_unit", 1, props.locale)
			: retention.state === "pending"
				? "Pending"
				: "–"
	return (
		<PlayerCard title="Day 7 retention">
			<GameQueryState
				{...sectionStateOf(props, query, response, cohortSize !== null)}
			>
				<Figures
					items={[
						{
							label: "Players first seen",
							value: figure(cohortSize, "number", 0, props.locale),
						},
						{
							label: "Back by day 7",
							value: figure(retained, "number", 0, props.locale),
						},
						{ label: "Day 7 retention", value: retentionText },
					]}
				/>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * The page's main chart: active, new and returning players per day, with the Compare toggle that
 * overlays the previous period and the summary table beside it.
 *
 * @param props.section the page's section props
 * @param props.previousRange the range before the page range, or null when it has none
 * @param props.compare whether the previous period overlays the chart
 * @param props.onCompareChange writes the Compare choice to the URL
 */
export function PlayerActivityChart({
	section,
	previousRange,
	compare,
	onCompareChange,
}: {
	section: PlayerSectionProps
	previousRange: TimeRange | null
	compare: boolean
	onCompareChange: (compare: boolean) => void
}) {
	const template = dailyTemplate(activityMetrics, section.serverId)
	const query = useQuery({
		...playerQuery(section.projectId, template, section.range),
		enabled: section.ready && section.disabledMessage === undefined,
		refetchInterval: section.refetchInterval,
	})
	const previousQuery = useQuery({
		...playerQuery(section.projectId, template, previousRange ?? section.range),
		enabled:
			section.ready &&
			section.disabledMessage === undefined &&
			compare &&
			previousRange !== null,
	})
	const response = query.data
	const previousResponse = previousQuery.data
	const lines = [
		{ name: "Active players", metric: playerMetric.dau },
		{ name: "New", metric: playerMetric.newActors },
		{ name: "Returning", metric: playerMetric.returningActors },
	].map((line) => ({
		name: line.name,
		values: response ? seriesValues(response, line.metric) : [],
		previousValues: previousResponse
			? seriesValues(previousResponse, line.metric)
			: [],
	}))
	const hasData = lines.some((line) =>
		line.values.some((value) => value !== null)
	)
	const chartSeries = lines.flatMap((line) =>
		compare
			? [
					{ name: line.name, values: line.values },
					{
						name: `${line.name} (previous period)`,
						values: line.previousValues,
					},
				]
			: [{ name: line.name, values: line.values }]
	)
	const summaryRows: SummaryRow[] = lines.map((line) => ({
		label: line.name,
		summary: summarizeSeries(line.values, line.previousValues),
	}))
	return (
		<div className="flex flex-col gap-3">
			<CompareToggle compare={compare} onChange={onCompareChange} />
			<GameQueryState {...sectionStateOf(section, query, response, hasData)}>
				{response && (
					<div className="grid gap-4 xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
						<TimeSeriesChart
							className="h-72 w-full"
							timestamps={[...(response.timestamps ?? [])]}
							bucketSeconds={dailyBucketSeconds}
							from={Date.parse(response.from) / 1000}
							to={Date.parse(response.to) / 1000}
							series={chartSeries}
							legend="bottom"
							format={{ id: "number", decimals: 0 }}
							locale={section.locale}
						/>
						<div className="overflow-x-auto">
							<SummaryTable
								label="Players"
								rows={summaryRows}
								formatValue={(value) =>
									formatValue(value, "number", 0, section.locale)
								}
							/>
						</div>
					</div>
				)}
			</GameQueryState>
		</div>
	)
}
