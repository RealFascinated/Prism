import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { FilterChips } from "@/components/filter-chips"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
import { PageHeader } from "@/components/page-header"
import { GameQueryState } from "@/components/game-query-state"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import {
	type CohortMatrixCell,
	type CohortMatrixRow,
	classifyCohortCell,
	groupSummaries,
	kpiOffsets,
	matrixPageState,
	returnIntervalDays,
	returnKpi,
	rowsOfGroup,
	startsBeforeHistory,
	weightedCurve,
} from "@/lib/cohort-table"
import { formatDate } from "@/lib/format"
import { formatValue } from "@/lib/formats"
import { actorKindsQuery } from "@/lib/queries/actors"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import { humanize } from "@/lib/display"
import {
	cohortTemplate,
	groupLabelOf,
	isPlayerKindEnabled,
	numberOrNull,
	playerMetric,
	playerQuery,
	tableFigures,
} from "@/lib/queries/players"
import { resolveAt } from "@/lib/queries/server-analytics"
import {
	activeGroupFilter,
	type CohortSplit,
	retentionHorizonChoices,
	retentionMinimumCohort,
	type RetentionSearch,
	retentionTemplate,
	returnIntervalTemplate,
} from "@/lib/queries/retention"
import {
	type MinecraftServer,
	minecraftServersQuery,
} from "@/lib/queries/servers"
import { CohortTable } from "./cohort-table"
import { type CurveLine, RetentionCurve } from "./retention-curve"
import { allServers, serverOptionsOf } from "./players-page"

/** The text every section shows when the project does not enable players. */
const playersDisabledMessage = "Player tracking is turned off for this project."

/** The split choice that turns splitting off. */
const noSplit = "none"

/** The split keys the page offers, by their labels. */
const splitLabels: Record<CohortSplit | typeof noSplit, string> = {
	[noSplit]: "No split",
	join_host: "Join domain",
	country: "Country",
	platform: "Platform",
	server: "Baseline server",
	dropped_off: "Dropped off within 10 minutes",
}

/** The labels of the dropped-off groups. */
const droppedOffLabels: Record<string, string> = {
	dropped: "Dropped off within 10 minutes",
	stayed: "Stayed",
	unknown: "Unknown",
}

/** The labels of the period choices. */
const periodLabels = { day: "Day", week: "Week", month: "Month" } as const

/** The labels of the retention variants. */
const variantLabels = {
	exact: "Exact",
	rolling: "Rolling",
	survival: "Survival",
} as const

/**
 * The label of a split group as the user reads it. Servers show their name, dropped-off groups
 * their state, and everything else the backend's label for unknown and unattributed rows.
 *
 * @param split the split the groups belong to
 * @param serverNames the server label of each server ID
 * @param group the group as the answer names it
 */
function groupLabelOfSplit(
	split: CohortSplit | undefined,
	serverNames: Readonly<Record<string, string>>,
	group: string
): string {
	if (split === "server") {
		return serverNames[group] ?? group
	}
	if (split === "dropped_off") {
		return droppedOffLabels[group] ?? humanize(group)
	}
	if (split === "platform") {
		return humanize(group)
	}
	return groupLabelOf(group)
}

/**
 * The Retention page: how many players came back on each day after their first entry, the return
 * KPIs, the average return interval and the cohort table. Network scope by default; the server
 * filter narrows the cohorts to players who visited that server.
 *
 * @param props the project, the page's search state and its URL writer
 */
export function RetentionPage({
	projectId,
	now,
	search,
	onSearchChange,
}: {
	projectId: string
	now: number
	search: RetentionSearch
	onSearchChange: (patch: Partial<RetentionSearch>) => void
}) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const refetchInterval = gameRefreshIntervalMs(search)
	const kinds = useQuery(actorKindsQuery(projectId))
	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const servers: MinecraftServer[] = [
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	]
	const playersOff =
		kinds.data !== undefined && !isPlayerKindEnabled(kinds.data)
	const enabled = kinds.isSuccess && !playersOff
	const matrixQuery = useQuery({
		...playerQuery(projectId, retentionTemplate(search), range),
		enabled,
		refetchInterval,
	})
	const enteredQuery = useQuery({
		...playerQuery(projectId, cohortTemplate(search.server), range),
		enabled,
		refetchInterval,
	})
	const intervalQuery = useQuery({
		...playerQuery(projectId, returnIntervalTemplate(search.server), range),
		enabled,
		refetchInterval,
	})
	const gameAnalyticsKey = ["projects", projectId, "game-analytics"] as const
	const loading = useIsFetching({ queryKey: gameAnalyticsKey }) > 0

	const matrix = matrixQuery.data?.cohort_matrix
	const entered =
		enteredQuery.data === undefined
			? null
			: numberOrNull(
					tableFigures(enteredQuery.data).get(playerMetric.cohortSize) ?? null
				)
	const pageState =
		matrix === undefined
			? "ready"
			: matrixPageState(matrix.status, matrix.rows, entered)
	const groupFilter = activeGroupFilter(search)
	const serverNames = serverOptionsOf(servers)
	const groupLabel = (group: string) =>
		groupLabelOfSplit(search.split, serverNames, group)

	const allRows = matrix?.rows ?? []
	const reportedRows = allRows.filter(
		(row) =>
			!row.suppressed &&
			(groupFilter === undefined || row.group === groupFilter)
	)
	const hiddenCohorts = allRows.filter((row) => row.suppressed).length
	const chips = groupSummaries(allRows).map((summary) => ({
		value: summary.group,
		label: groupLabel(summary.group),
		count: summary.entrants,
	}))
	const curveLines: CurveLine[] = [
		{
			name: groupFilter === undefined ? "All players" : groupLabel(groupFilter),
			values: curveValues(reportedRows, search.horizon),
		},
	]
	if (search.split !== undefined && groupFilter === undefined) {
		for (const summary of groupSummaries(allRows)) {
			curveLines.push({
				name: groupLabel(summary.group),
				values: curveValues(
					rowsOfGroup(allRows, summary.group),
					search.horizon
				),
			})
		}
	}

	const outsideHistory =
		matrix !== undefined &&
		startsBeforeHistory(
			matrix.history_from,
			resolveAt(range, new Date(now)).from.toISOString()
		)
	const matrixSection = {
		pending: kinds.isPending || matrixQuery.isPending || enteredQuery.isPending,
		error: kinds.error ?? matrixQuery.error ?? enteredQuery.error,
		onRetry: () => {
			void kinds.refetch()
			void matrixQuery.refetch()
			void enteredQuery.refetch()
		},
		disabledMessage: playersOff ? playersDisabledMessage : undefined,
		empty: pageState !== "ready" || reportedRows.length === 0,
		emptyMessage: emptyMessageOf(pageState),
		notices: noticesOf({
			status: matrix?.status,
			outsideHistory,
			historyFrom: matrix?.history_from,
			hiddenCohorts,
			locale,
		}),
	}
	const intervalSection = {
		pending: kinds.isPending || intervalQuery.isPending,
		error: kinds.error ?? intervalQuery.error,
		onRetry: () => void intervalQuery.refetch(),
		disabledMessage: playersOff ? playersDisabledMessage : undefined,
	}
	const interval = intervalQuery.data?.return_interval
	const intervalDays = returnIntervalDays(
		interval?.average_return_interval_ms ?? null
	)
	const intervalEmpty =
		interval === undefined ||
		interval.status === "building" ||
		intervalDays === null
	const kpis = kpiOffsets.map((offset) => returnKpi(reportedRows, offset))

	return (
		<div className="flex flex-col gap-4">
			<PageHeader title="Retention">
				<OptionSelect
					id="retention-server"
					aria-label="Server"
					value={search.server ?? allServers}
					options={serverNames}
					onValueChange={(next) =>
						onSearchChange({ server: next === allServers ? undefined : next })
					}
				/>
			</PageHeader>
			<GamePageToolbar
				search={search}
				now={now}
				loading={loading}
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: gameAnalyticsKey })
				}
				onSearchChange={onSearchChange}
			/>
			<div className="flex flex-wrap gap-2">
				<OptionSelect
					id="retention-period"
					aria-label="Cohort period"
					value={search.period}
					options={periodLabels}
					onValueChange={(next) => onSearchChange({ period: next })}
				/>
				<OptionSelect
					id="retention-variant"
					aria-label="Retention variant"
					value={search.variant}
					options={variantLabels}
					onValueChange={(next) => onSearchChange({ variant: next })}
				/>
				<OptionSelect
					id="retention-horizon"
					aria-label="Horizon"
					value={String(search.horizon)}
					options={Object.fromEntries(
						retentionHorizonChoices.map((days) => [
							String(days),
							`${days} days`,
						])
					)}
					onValueChange={(next) => onSearchChange({ horizon: Number(next) })}
				/>
				<OptionSelect
					id="retention-split"
					aria-label="Split"
					value={search.split ?? noSplit}
					options={splitLabels}
					onValueChange={(next) =>
						onSearchChange({
							split: next === noSplit ? undefined : next,
							filter: undefined,
						})
					}
				/>
			</div>
			<div className="grid gap-4 md:grid-cols-3">
				{kpiOffsets.map((offset, index) => (
					<Card key={offset}>
						<CardHeader>
							<CardTitle>Day {offset} return</CardTitle>
						</CardHeader>
						<CardContent>
							<GameQueryState {...matrixSection} empty={matrixSection.empty}>
								<ReturnKpi
									day={offset}
									kpi={kpis[index]}
									horizon={search.horizon}
									minimumCohort={retentionMinimumCohort}
									locale={locale}
								/>
							</GameQueryState>
						</CardContent>
					</Card>
				))}
			</div>
			<div className="grid gap-4 md:grid-cols-[1fr_2fr]">
				<Card>
					<CardHeader>
						<CardTitle>Average return interval</CardTitle>
					</CardHeader>
					<CardContent>
						<GameQueryState
							{...intervalSection}
							empty={intervalEmpty}
							emptyMessage={
								interval?.status === "building"
									? "History is still building."
									: "No player returned in this range."
							}
						>
							<p className="text-2xl font-semibold tabular-nums">
								{formatValue(intervalDays ?? 0, "number", 1, locale)} days
							</p>
							<p className="text-sm text-muted-foreground">
								Returning players{" "}
								{formatValue(
									interval?.returning_actors ?? 0,
									"number",
									0,
									locale
								)}
							</p>
						</GameQueryState>
					</CardContent>
				</Card>
				<Card>
					<CardHeader>
						<CardTitle>How this is counted</CardTitle>
					</CardHeader>
					<CardContent className="flex flex-col gap-1 text-sm text-muted-foreground">
						<p>Day 0 is the first day a player is seen.</p>
						<p>A return is any activity on day N.</p>
						<p>Cohorts under {retentionMinimumCohort} players are hidden.</p>
						<p>Open windows show Pending.</p>
						<p>
							Rates are weighted by players, so a larger cohort counts for more.
						</p>
					</CardContent>
				</Card>
			</div>
			<Card>
				<CardHeader>
					<CardTitle>Return curve</CardTitle>
				</CardHeader>
				<CardContent>
					<GameQueryState {...matrixSection}>
						<RetentionCurve
							horizon={search.horizon}
							lines={curveLines}
							locale={locale}
						/>
					</GameQueryState>
				</CardContent>
			</Card>
			<Card>
				<CardHeader>
					<CardTitle>Cohorts</CardTitle>
				</CardHeader>
				<CardContent className="flex flex-col gap-3">
					{search.split !== undefined && (
						<FilterChips
							label="Cohort filter"
							options={chips}
							selected={groupFilter === undefined ? [] : [groupFilter]}
							onChange={(next) =>
								onSearchChange({
									filter: next.find((value) => value !== groupFilter),
								})
							}
						/>
					)}
					<GameQueryState {...matrixSection}>
						<CohortTable
							rows={reportedRows}
							period={search.period}
							horizon={search.horizon}
							minimumCohort={retentionMinimumCohort}
							showGroup={search.split !== undefined}
							groupLabel={groupLabel}
							locale={locale}
						/>
					</GameQueryState>
				</CardContent>
			</Card>
		</div>
	)
}

/**
 * The text an empty matrix shows, by the state it is in.
 *
 * @param state the matrix's page state
 */
function emptyMessageOf(
	state: ReturnType<typeof matrixPageState>
): string | undefined {
	switch (state) {
		case "building":
			return "History is still building."
		case "no-entrants":
			return "No players entered in this range."
		case "insufficient-sample":
			return `No cohort has ${retentionMinimumCohort} players in this range.`
		case "ready":
			return undefined
	}
}

/**
 * The weighted curve of a set of rows as plain values, one per offset: null where no player has
 * settled, so the chart leaves a gap.
 *
 * @param rows the reported cohort rows
 * @param horizon the last offset in days
 */
function curveValues(rows: readonly CohortMatrixRow[], horizon: number) {
	return weightedCurve(rows, horizon).map(
		(point: CohortMatrixCell) => point.fraction ?? null
	)
}

/**
 * The notes a matrix adds above its figures: partial history, a range before the retained history
 * and the cohorts hidden for being too small.
 *
 * @param notice.status the matrix's coverage status
 * @param notice.outsideHistory whether the range starts before the retained history
 * @param notice.historyFrom the first retained day, as YYYY-MM-DD
 * @param notice.hiddenCohorts how many cohorts are under the minimum
 * @param notice.locale the locale dates are formatted in
 */
function noticesOf(notice: {
	status: string | undefined
	outsideHistory: boolean
	historyFrom: string | undefined
	hiddenCohorts: number
	locale: string
}): string[] {
	const notices: string[] = []
	if (notice.status === "partial") {
		notices.push("Days before the retained history are not counted.")
	}
	if (notice.outsideHistory && notice.historyFrom !== undefined) {
		notices.push(
			`Retained history starts ${formatDate(notice.historyFrom, notice.locale)}. Earlier cohorts are not counted.`
		)
	}
	if (notice.hiddenCohorts > 0) {
		notices.push(
			`${notice.hiddenCohorts} ${notice.hiddenCohorts === 1 ? "cohort" : "cohorts"} under ${retentionMinimumCohort} players hidden.`
		)
	}
	return notices
}

/**
 * One return KPI: the rate, or Pending or a dash when it has none, and the counts behind it.
 *
 * @param props.day the day offset the KPI reports
 * @param props.kpi the KPI's counts at that offset
 * @param props.horizon the page's horizon, in days
 * @param props.minimumCohort the smallest cohort a rate is shown for
 * @param props.locale the locale the rate is formatted in
 */
function ReturnKpi({
	day,
	kpi,
	horizon,
	minimumCohort,
	locale,
}: {
	day: number
	kpi: CohortMatrixCell | undefined
	horizon: number
	minimumCohort: number
	locale: string
}) {
	if (day > horizon) {
		return (
			<p className="text-sm text-muted-foreground">
				Needs a horizon of {day} days.
			</p>
		)
	}
	if (kpi === undefined) {
		return <p className="text-2xl font-semibold">–</p>
	}
	const state = classifyCohortCell(kpi, minimumCohort)
	const rateText =
		state === "value" || state === "zero"
			? formatValue(kpi.fraction ?? 0, "percent_unit", 1, locale)
			: state === "pending" || state === "immature"
				? "Pending"
				: "–"
	return (
		<>
			<p className="text-2xl font-semibold tabular-nums">{rateText}</p>
			<p className="text-sm text-muted-foreground tabular-nums">
				Returned {kpi.returned} · Lost {kpi.lost} · Pending {kpi.pending}
			</p>
		</>
	)
}
