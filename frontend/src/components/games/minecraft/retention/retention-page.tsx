import { useQuery } from "@tanstack/react-query"
import { FilterChips } from "@/components/shared/filter-chips"
import {
	GamePageToolbar,
	useGameAnalyticsRefresh,
} from "@/components/games/game-page-toolbar"
import { useLocale } from "@/components/providers/locale-provider"
import { OptionSelect } from "@/components/shared/option-select"
import { GameQueryState } from "@/components/games/game-query-state"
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
	weightedCurve,
} from "@/lib/games/cohort-table"
import { countryName, unattributedLabel } from "@/lib/games/game-values"
import { formatValue } from "@/lib/format/formats"
import { actorKindsQuery } from "@/lib/queries/actors"
import { cardQueryState } from "@/lib/queries/games/card-state"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import { humanize } from "@/lib/panels/display"
import {
	cohortTemplate,
	groupLabelOf,
	isPlayerKindEnabled,
	playerMetric,
	playerQuery,
	tableFigures,
} from "@/lib/queries/players/players"
import { numberOrNull } from "@/lib/format/numbers"
import {
	activeGroupFilter,
	type CohortSplit,
	retentionHorizonChoices,
	retentionMinimumCohort,
	type RetentionSearch,
	retentionTemplate,
	returnIntervalTemplate,
} from "@/lib/queries/players/retention"
import { useMinecraftServers } from "@/lib/queries/servers/servers"
import { CohortTable } from "@/components/games/minecraft/retention/cohort-table"
import {
	type CurveLine,
	RetentionCurve,
} from "@/components/games/minecraft/retention/retention-curve"
import {
	FigureBar,
	ChartPanel,
	PageColumn,
	type StatItem,
	TablePanel,
	playersDisabledMessage,
	processingMessage,
} from "@/components/games/minecraft/page-kit"
import {
	ServerSelect,
	serverOptionsOf,
} from "@/components/games/minecraft/servers/server-select"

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
 * @param locale the page locale
 */
function groupLabelOfSplit(
	split: CohortSplit | undefined,
	serverNames: Readonly<Record<string, string>>,
	group: string,
	locale: string
): string {
	if (group === "none" || groupLabelOf(group) === unattributedLabel) {
		return "Unknown"
	}
	if (split === "country") {
		return countryName(groupLabelOf(group), locale)
	}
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
	const range = resolveGameRange(search, now)
	const refetchInterval = gameRefreshIntervalMs(search)
	const kinds = useQuery(actorKindsQuery(projectId))
	const { servers } = useMinecraftServers(projectId)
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
	const { loading, refresh } = useGameAnalyticsRefresh(projectId)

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
		groupLabelOfSplit(search.split, serverNames, group, locale)

	const allRows = matrix?.rows ?? []
	const reportedRows = allRows.filter(
		(row) =>
			!row.suppressed &&
			(groupFilter === undefined || row.group === groupFilter)
	)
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

	const matrixState = cardQueryState([kinds, matrixQuery, enteredQuery])
	const matrixSection = {
		pending: matrixState.pending,
		error: matrixState.error,
		onRetry: () => {
			void kinds.refetch()
			void matrixQuery.refetch()
			void enteredQuery.refetch()
		},
		disabledMessage: playersOff ? playersDisabledMessage : undefined,
		empty: pageState !== "ready" || reportedRows.length === 0,
		emptyMessage: emptyMessageOf(pageState),
	}
	const intervalState = cardQueryState([kinds, intervalQuery])
	const interval = intervalQuery.data?.return_interval
	const intervalDays = returnIntervalDays(
		interval?.average_return_interval_ms ?? null
	)
	const intervalEmpty =
		interval === undefined ||
		interval.status === "building" ||
		intervalDays === null
	const kpis = kpiOffsets.map((offset) => returnKpi(reportedRows, offset))

	const figures: (StatItem & { id: string })[] = [
		...kpiOffsets.map((offset, index) => ({
			id: `day-${offset}`,
			...returnFigure(
				offset,
				kpis[index],
				search.horizon,
				matrixState.pending,
				matrixState.error !== undefined,
				locale
			),
		})),
		{
			id: "interval",
			label: "Average return interval",
			value: intervalEmpty
				? "–"
				: `${formatValue(intervalDays, "number", 1, locale)} days`,
			detail: intervalEmpty
				? intervalState.error === undefined
					? undefined
					: "Could not load."
				: `${formatValue(interval.returning_actors, "number", 0, locale)} returning players`,
			warn: intervalEmpty && intervalState.error !== undefined,
			pending: intervalState.pending,
		},
	]

	return (
		<PageColumn>
			<GamePageToolbar
				title="Retention"
				filters={
					<>
						<ServerSelect
							id="retention-server"
							serverId={search.server}
							options={serverNames}
							onChange={(server) => onSearchChange({ server })}
						/>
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
							onValueChange={(next) =>
								onSearchChange({ horizon: Number(next) })
							}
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
					</>
				}
				search={search}
				now={now}
				loading={loading}
				onRefresh={refresh}
				onSearchChange={onSearchChange}
			/>
			<ChartPanel size="main" figures={<FigureBar items={figures} />}>
				<GameQueryState {...matrixSection} empty={false} layout="chart">
					<RetentionCurve
						horizon={search.horizon}
						lines={matrixSection.empty ? [] : curveLines}
						locale={locale}
						emptyMessage={
							matrixSection.empty
								? (matrixSection.emptyMessage ?? "No data in this range.")
								: undefined
						}
					/>
				</GameQueryState>
			</ChartPanel>
			{!matrixSection.empty && (
				<TablePanel
					title="Cohorts"
					action={
						search.split !== undefined && (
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
						)
					}
				>
					<GameQueryState {...matrixSection} layout="table">
						<CohortTable
							className="rounded-none border-0 border-t"
							rows={reportedRows}
							period={search.period}
							horizon={search.horizon}
							minimumCohort={retentionMinimumCohort}
							showGroup={search.split !== undefined}
							groupLabel={groupLabel}
							locale={locale}
						/>
					</GameQueryState>
				</TablePanel>
			)}
		</PageColumn>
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
			return processingMessage
		case "no-entrants":
			return "No new players in this range."
		case "insufficient-sample":
			return "Not enough new players in this range yet."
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
 * One return figure: the rate, or a dash when it has none, and how many returned.
 *
 * @param day the day offset the figure reports
 * @param kpi the counts at that offset
 * @param horizon the page's horizon, in days
 * @param pending whether the matrix is still loading
 * @param failed whether the matrix queries failed, so a missing value shows the failure
 * @param locale the locale the figure is formatted in
 */
function returnFigure(
	day: number,
	kpi: CohortMatrixCell | undefined,
	horizon: number,
	pending: boolean,
	failed: boolean,
	locale: string
): StatItem {
	const label = `Day ${day} return`
	if (day > horizon) {
		return { label, value: "–", detail: `Needs a ${day} day horizon` }
	}
	if (kpi === undefined && failed) {
		return { label, value: "–", detail: "Could not load.", warn: true }
	}
	if (pending || kpi === undefined) {
		return { label, value: "–", pending }
	}
	const state = classifyCohortCell(kpi, retentionMinimumCohort)
	const isOpen = state === "pending" || state === "immature"
	const hasValue = state === "value" || state === "zero"
	const value = hasValue
		? formatValue(kpi.fraction ?? 0, "percent_unit", 1, locale)
		: "–"
	const returned = formatValue(kpi.returned, "number", 0, locale)
	return {
		label,
		value,
		detail: hasValue
			? `${returned} returned`
			: isOpen
				? `${returned} returned so far`
				: undefined,
	}
}
