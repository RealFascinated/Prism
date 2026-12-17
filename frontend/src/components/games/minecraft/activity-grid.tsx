import { GameQueryState } from "@/components/game-query-state"
import { formatValue } from "@/lib/formats"
import {
	type ActivityMatrixCell,
	activityMatrix,
	distributionMeasure,
	observedGridHours,
} from "@/lib/queries/players"
import { ChartPanel, processingMessage } from "./page-kit"
import type { PlayerSectionProps } from "./player-activity"
import { useDistributionQuery } from "./session-distribution"

/** A Monday in UTC; the weekday names are read from the days that follow it. */
const mondayAnchor = Date.UTC(2026, 0, 5)

/**
 * The short name of an ISO weekday in the locale.
 *
 * @param weekday the ISO weekday, Monday as 1
 * @param locale the page locale
 */
function weekdayLabel(weekday: number, locale: string): string {
	const day = new Date(mondayAnchor + (weekday - 1) * 86_400_000)
	return new Intl.DateTimeFormat(locale, {
		weekday: "short",
		timeZone: "UTC",
	}).format(day)
}

/**
 * The text a cell reads out and shows on hover: its weekday, hour, mean active players and the
 * hours behind the mean.
 *
 * @param cell the matrix cell
 * @param weekdayText the weekday's name
 * @param locale the page locale
 */
function cellText(
	cell: ActivityMatrixCell,
	weekdayText: string,
	locale: string
): string {
	const time = `${weekdayText} ${String(cell.hour).padStart(2, "0")}:00 UTC`
	if (cell.averageActors === null) {
		return `${time}: not observed`
	}
	const average = formatValue(cell.averageActors, "number", 1, locale)
	return `${time}: ${average} active players on average over ${cell.observedHours} observed hours`
}

/** Hours that get a label along the top of the grid. */
const labelledHours = new Set([0, 6, 12, 18])

/** The props of the grid's rows: the matrix, and the scale its shading is set against. */
type ActivityRowsProps = {
	matrix: ActivityMatrixCell[][]
	largest: number
	locale: string
}

/**
 * The weekday by hour grid. Each cell shades by its mean active players against the busiest cell
 * and is named by its weekday and hour; unobserved cells stay neutral, so they never read as quiet.
 *
 * @param props the matrix, the busiest mean and the page locale
 */
function ActivityRows({ matrix, largest, locale }: ActivityRowsProps) {
	return (
		<div className="flex min-h-0 flex-1 flex-col gap-px">
			{matrix.map((row) => {
				const weekday = row[0].weekday
				const weekdayText = weekdayLabel(weekday, locale)
				return (
					<div
						key={weekday}
						className="grid min-h-0 flex-1 grid-cols-[2.5rem_repeat(24,minmax(0,1fr))] gap-px"
					>
						<span className="flex items-center text-xs text-muted-foreground">
							{weekdayText}
						</span>
						{row.map((cell) => {
							const ratio =
								cell.averageActors === null
									? null
									: cell.averageActors / largest
							return (
								<div
									key={cell.hour}
									role="img"
									aria-label={cellText(cell, weekdayText, locale)}
									title={cellText(cell, weekdayText, locale)}
									className={
										ratio === null ? "rounded-[2px] bg-muted" : "rounded-[2px]"
									}
									style={
										ratio === null
											? undefined
											: {
													backgroundColor: `color-mix(in oklab, var(--chart-1) ${Math.round(ratio * 100)}%, transparent)`,
												}
									}
								/>
							)
						})}
					</div>
				)
			})}
		</div>
	)
}

/**
 * When in the week players are active: the mean active players in each UTC weekday and hour over
 * the page range. The grid fills the card height.
 *
 * @param props the page's section props
 */
export function ActivityGridCard({ section }: { section: PlayerSectionProps }) {
	const query = useDistributionQuery(section, distributionMeasure.activityGrid)
	const answer = query.data?.distribution
	const cells = answer?.grid ?? []
	const observed = observedGridHours(cells)
	const matrix = activityMatrix(cells)
	const largest = Math.max(1, ...cells.map((cell) => cell.average_actors ?? 0))
	const empty = answer === undefined || answer.status !== "ok" || observed === 0
	return (
		<ChartPanel title="Activity by weekday and hour (UTC)">
			<GameQueryState
				layout="chart"
				pending={!section.ready || query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				disabledMessage={section.disabledMessage}
				empty={empty}
				emptyMessage={
					answer !== undefined && answer.status !== "ok"
						? processingMessage
						: "No activity in this range."
				}
			>
				<div
					role="group"
					aria-label="Activity by weekday and hour"
					className="flex h-full min-h-0 flex-col gap-1"
				>
					<div className="grid grid-cols-[2.5rem_repeat(24,minmax(0,1fr))] gap-px text-xs text-muted-foreground tabular-nums">
						<span />
						{matrix[0].map((cell) => (
							<span key={cell.hour} className="text-center">
								{labelledHours.has(cell.hour)
									? String(cell.hour).padStart(2, "0")
									: ""}
							</span>
						))}
					</div>
					<ActivityRows
						matrix={matrix}
						largest={largest}
						locale={section.locale}
					/>
				</div>
			</GameQueryState>
		</ChartPanel>
	)
}
