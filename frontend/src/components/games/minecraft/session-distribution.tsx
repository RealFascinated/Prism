import { useQuery } from "@tanstack/react-query"
import type { ReactNode } from "react"
import { GameQueryState } from "@/components/game-query-state"
import { formatValue } from "@/lib/formats"
import {
	type BucketRange,
	bucketRanges,
	distributionMeasure,
	distributionStateOf,
	distributionTemplate,
	type DistributionMeasure,
	type DistributionState,
	playerQuery,
} from "@/lib/queries/players"
import { ChartPanel, FigureBar, figure, processingMessage } from "./page-kit"
import { type PlayerSectionProps, sectionQueryState } from "./player-activity"

/**
 * A distribution query of the Players page over the page range, narrowed by the server filter. It
 * waits for the project's player kind and is read again on the page's refresh interval.
 *
 * @param section the page's section props
 * @param measure the distribution to compute
 */
export function useDistributionQuery(
	section: PlayerSectionProps,
	measure: DistributionMeasure
) {
	return useQuery({
		...playerQuery(
			section.projectId,
			distributionTemplate(measure, section.serverId),
			section.range
		),
		enabled: section.ready && section.disabledMessage === undefined,
		refetchInterval: section.refetchInterval,
	})
}

/**
 * The actors a bucket distribution describes: the sum of its counts. Null while any count is
 * unknown, so a partial answer is never read as a complete one.
 *
 * @param counts the actors per bucket, or undefined when the answer has none
 */
function totalOf(
	counts: readonly (number | null)[] | undefined
): number | null {
	if (counts === undefined || counts.some((count) => count === null)) {
		return null
	}
	return counts.reduce<number>((total, count) => total + (count ?? 0), 0)
}

/**
 * A duration in the locale's format, for a bucket edge.
 *
 * @param milliseconds the duration
 * @param locale the page locale
 */
function durationLabel(milliseconds: number, locale: string): string {
	return milliseconds === 0
		? formatValue(0, "number", 0, locale)
		: formatValue(milliseconds, "duration_ms", 0, locale)
}

/** The props of one bar of a bucket chart. */
type DistributionBarsProps = {
	ranges: readonly BucketRange[]
	counts: readonly (number | null)[]
	locale: string
	/** The chart's name for screen readers, such as "Playtime per player". */
	label: string
}

/**
 * A column chart of bucket counts. Each column's height is its count against the largest one, and
 * its label is the bucket's lower edge; the full span of each bucket is read by screen readers. An
 * unknown count shows a dash and no column.
 *
 * @param props the bucket spans, their counts and the chart's name
 */
function DistributionBars({
	ranges,
	counts,
	locale,
	label,
}: DistributionBarsProps) {
	const largest = Math.max(1, ...counts.map((count) => count ?? 0))
	return (
		<ul
			aria-label={label}
			aria-description={`Player counts across ${ranges.length} duration ranges.`}
			className="flex h-full min-h-0 items-stretch gap-2"
		>
			{ranges.map((range, index) => {
				const count = counts[index] ?? null
				const lowerText = durationLabel(range.lower, locale)
				const spanText =
					range.upper === null
						? `${lowerText} or more`
						: `${lowerText} to ${durationLabel(range.upper, locale)}`
				return (
					<li
						key={range.lower}
						className="flex min-w-0 flex-1 flex-col items-center gap-1.5"
					>
						<span className="text-xs text-muted-foreground tabular-nums">
							{count === null ? "–" : formatValue(count, "number", 0, locale)}
						</span>
						<div className="flex min-h-0 w-full flex-1 items-end">
							<div
								aria-hidden
								className="w-full rounded-t-sm bg-chart-1/80"
								style={{ height: `${((count ?? 0) / largest) * 100}%` }}
							/>
						</div>
						<span className="max-w-full truncate text-xs text-muted-foreground">
							{range.upper === null ? `${lowerText}+` : lowerText}
						</span>
						<span className="sr-only">{spanText}</span>
					</li>
				)
			})}
		</ul>
	)
}

/** The message a distribution card shows instead of its chart. */
function stateMessage(state: DistributionState, emptyMessage: string): string {
	return state === "processing" ? processingMessage : emptyMessage
}

/** The props of a bucket card: the page's section props and its title. */
type BucketCardProps = {
	section: PlayerSectionProps
	title: string
	/** The chart's name for screen readers. */
	label: string
	measure: DistributionMeasure
	emptyMessage: string
}

/**
 * A card that charts one bucketed distribution, with its own loading, error and empty states.
 *
 * @param props the section props, card text and the distribution to chart
 */
function BucketCard({
	section,
	title,
	label,
	measure,
	emptyMessage,
	figures,
}: BucketCardProps & { figures?: ReactNode }) {
	const query = useDistributionQuery(section, measure)
	const answer = query.data?.distribution
	const counts = answer?.counts
	const population = totalOf(counts)
	const state =
		answer === undefined ? "empty" : distributionStateOf(answer, population)
	return (
		<ChartPanel title={title} figures={figures}>
			<GameQueryState
				layout="chart"
				{...sectionQueryState(section, query)}
				disabledMessage={section.disabledMessage}
				empty={state !== "ready"}
				emptyMessage={stateMessage(state, emptyMessage)}
			>
				{answer !== undefined && counts !== undefined && (
					<DistributionBars
						ranges={bucketRanges(answer.edges ?? [])}
						counts={counts}
						locale={section.locale}
						label={label}
					/>
				)}
			</GameQueryState>
		</ChartPanel>
	)
}

/**
 * How long first sessions last: a column per bucket of connected time, with the share of first
 * sessions that left within ten minutes and the figures behind it.
 *
 * @param props the page's section props
 */
export function FirstSessionCard({ section }: { section: PlayerSectionProps }) {
	const dropoff = useDistributionQuery(
		section,
		distributionMeasure.earlyDropoff
	)
	const dropoffAnswer = dropoff.data?.distribution
	const firstSessions = useDistributionQuery(
		section,
		distributionMeasure.firstSession
	)
	const answer = firstSessions.data?.distribution
	const dropoffState = sectionQueryState(section, dropoff)
	const firstSessionsState = sectionQueryState(section, firstSessions)
	const locale = section.locale
	const eligible = dropoffAnswer?.eligible ?? null
	const figures = (
		<FigureBar
			items={[
				{
					label: "Left within 10 min",
					value: figure(
						dropoffAnswer?.early_dropoff_rate ?? null,
						"percent_unit",
						1,
						locale
					),
					detail: dropoffState.unavailable
						? "Could not load."
						: dropoffAnswer?.dropped === undefined || eligible === null
							? undefined
							: `${figure(dropoffAnswer.dropped, "number", 0, locale)} of ${figure(eligible, "number", 0, locale)}`,
					pending: dropoffState.pending,
					warn: dropoffState.unavailable,
				},
				{
					label: "First sessions",
					value: figure(eligible, "number", 0, locale),
					detail: !dropoffState.unavailable ? "Settled" : "Could not load.",
					pending: dropoffState.pending,
					warn: dropoffState.unavailable,
				},
				{
					label: "Pending",
					value: figure(answer?.pending ?? null, "number", 0, locale),
					detail: !firstSessionsState.unavailable
						? "Outcome not known yet"
						: "Could not load.",
					pending: firstSessionsState.pending,
					warn: firstSessionsState.unavailable,
				},
			]}
		/>
	)
	return (
		<BucketCard
			section={section}
			title="First session length"
			label="First session length"
			measure={distributionMeasure.firstSession}
			emptyMessage="No first sessions in this range."
			figures={figures}
		/>
	)
}

/**
 * How long players wait before a second session: a column per gap bucket, with the players who
 * never came back in the seven days and the ones whose week is still open.
 *
 * @param props the page's section props
 */
export function SecondSessionCard({
	section,
}: {
	section: PlayerSectionProps
}) {
	const query = useDistributionQuery(
		section,
		distributionMeasure.secondSessionGap
	)
	const answer = query.data?.distribution
	const state = sectionQueryState(section, query)
	const locale = section.locale
	const figures = (
		<FigureBar
			items={[
				{
					label: "No second session",
					value: figure(answer?.no_second ?? null, "number", 0, locale),
					detail: !state.unavailable ? "Within 7 days" : "Could not load.",
					pending: state.pending,
					warn: state.unavailable,
				},
				{
					label: "Pending",
					value: figure(answer?.pending ?? null, "number", 0, locale),
					detail: !state.unavailable ? "Week still open" : "Could not load.",
					pending: state.pending,
					warn: state.unavailable,
				},
			]}
		/>
	)
	return (
		<BucketCard
			section={section}
			title="Time to second session"
			label="Time to second session"
			measure={distributionMeasure.secondSessionGap}
			emptyMessage="No first sessions with a finished week in this range."
			figures={figures}
		/>
	)
}

/**
 * How much time each player spends connected in the range, as a column per bucket.
 *
 * @param props the page's section props
 */
export function PlaytimeCard({ section }: { section: PlayerSectionProps }) {
	return (
		<BucketCard
			section={section}
			title="Playtime per player"
			label="Playtime per player"
			measure={distributionMeasure.playtime}
			emptyMessage="No playtime in this range."
		/>
	)
}
