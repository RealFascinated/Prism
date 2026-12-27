import { GameQueryState } from "@/components/games/game-query-state"
import { formatValue } from "@/lib/format/formats"
import {
	type ActivityMatrixCell,
	activityMatrix,
	distributionMeasure,
	observedGridHours,
} from "@/lib/queries/players/players"
import {
	ChartPanel,
	processingMessage,
} from "@/components/games/minecraft/page-kit"
import {
	type PlayerSectionProps,
	sectionQueryState,
} from "@/components/games/minecraft/players/player-activity"
import { useDistributionQuery } from "@/components/games/minecraft/players/session-distribution"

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

const labelledHours = new Set([0, 6, 12, 18])

export function WeekGrid({
	values,
	locale,
	label,
}: {
	values: (number | null)[][]
	locale: string
	label: (weekday: string, day: number, hour: number) => string
}) {
	const largest = Math.max(1, ...values.flat().map((value) => value ?? 0))
	return (
		<div
			role="group"
			aria-label="Activity by weekday and hour"
			aria-description="Times are in UTC. More saturated cells show more activity."
			className="flex h-full min-h-0 flex-col gap-1"
		>
			<div className="grid grid-cols-[2.5rem_repeat(24,minmax(0,1fr))] gap-px text-xs text-muted-foreground tabular-nums">
				<span />
				{values[0].map((_, hour) => (
					<span key={hour} className="text-center">
						{labelledHours.has(hour) ? String(hour).padStart(2, "0") : ""}
					</span>
				))}
			</div>
			<div className="flex min-h-0 flex-1 flex-col gap-px">
				{values.map((row, day) => {
					const weekday = weekdayLabel(day + 1, locale)
					return (
						<div
							key={day}
							className="grid min-h-0 flex-1 grid-cols-[2.5rem_repeat(24,minmax(0,1fr))] gap-px"
						>
							<span className="flex items-center text-xs text-muted-foreground">
								{weekday}
							</span>
							{row.map((value, hour) => {
								const text = label(weekday, day, hour)
								return (
									<div
										key={hour}
										role="img"
										aria-label={text}
										title={text}
										className="rounded-[2px] bg-muted"
										style={
											value
												? {
														backgroundColor: `color-mix(in oklab, var(--chart-1) ${Math.round((value / largest) * 100)}%, var(--muted))`,
													}
												: undefined
										}
									/>
								)
							})}
						</div>
					)
				})}
			</div>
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
	const empty = answer === undefined || answer.status !== "ok" || observed === 0
	return (
		<ChartPanel title="Activity by weekday and hour (UTC)">
			<GameQueryState
				layout="chart"
				{...sectionQueryState(section, query)}
				disabledMessage={section.disabledMessage}
				empty={empty}
				emptyMessage={
					answer !== undefined && answer.status !== "ok"
						? processingMessage
						: "No activity in this range."
				}
			>
				<WeekGrid
					values={matrix.map((row) => row.map((cell) => cell.averageActors))}
					locale={section.locale}
					label={(weekday, day, hour) =>
						cellText(matrix[day][hour], weekday, section.locale)
					}
				/>
			</GameQueryState>
		</ChartPanel>
	)
}
