import { useRef } from "react"
import { cn } from "cn"
import { scrollEdgeFadeStyle, useScrollEdges } from "@/hooks/use-scroll-edges"
import { formatDate } from "@/lib/format/format"
import { formatValue } from "@/lib/format/formats"
import {
	type CohortMatrixRow,
	type CohortPeriod,
	cellAt,
	classifyCohortCell,
	cohortPeriodEnd,
} from "@/lib/games/cohort-table"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"

type CohortTableProps = {
	/** The reported cohort rows to show; suppressed rows are never passed in. */
	rows: readonly CohortMatrixRow[]
	period: CohortPeriod
	/** The last offset in days; the table has one column per offset from day 0 to it. */
	horizon: number
	minimumCohort: number
	/** Whether the group column is shown, which is only when the cohorts are split. */
	showGroup: boolean
	/** The label of a group as the user reads it. */
	groupLabel: (group: string) => string
	locale: string
	className?: string
}

/** The text and the screen-reader note of one cell, so a state never looks like a number. */
type CellContent = {
	text: string
	/** The rate from 0 to 1 that shades the cell, when it has one. */
	shade?: number
	/** What a screen reader announces with the text, for cells that have no rate. */
	note?: string
}

/**
 * The text of one cell. A rate shows as a percentage, a measured zero as 0%, an open window stays
 * blank, and anything without a rate is a dash that says why.
 *
 * @param cell the cell's counts
 * @param minimumCohort the smallest number of eligible players a rate needs
 * @param locale the locale percentages are formatted in
 */
function cellContentOf(
	cell: CohortMatrixRow["cells"][number],
	minimumCohort: number,
	locale: string
): CellContent {
	switch (classifyCohortCell(cell, minimumCohort)) {
		case "value":
		case "zero":
			return {
				text: formatValue(cell.fraction ?? 0, "percent_unit", 0, locale),
				shade: cell.fraction ?? 0,
			}
		case "pending":
		case "immature":
			return { text: "", note: "Pending" }
		case "insufficient":
			return { text: "–", note: "Too few players" }
		case "empty":
			return { text: "–", note: "No players" }
	}
}

/**
 * The label of an acquisition period: its first day, and for a week or a month the last day it
 * covers.
 *
 * @param periodStart the period's first day, as YYYY-MM-DD
 * @param period the period kind
 * @param locale the locale dates are formatted in
 */
function periodLabelOf(
	periodStart: string,
	period: CohortPeriod,
	locale: string
): string {
	if (period === "day") {
		return formatDate(periodStart, locale)
	}
	return `${formatDate(periodStart, locale)} – ${formatDate(cohortPeriodEnd(periodStart, period), locale)}`
}

/** The day columns a cohort table shows, up to the horizon: the days people compare. */
const keyOffsets = [1, 2, 3, 7, 14, 30, 60, 90]

/**
 * The day columns for a horizon: the key days within it, and the horizon itself.
 *
 * @param horizon the last day offset
 */
function shownOffsets(horizon: number): number[] {
	const offsets = keyOffsets.filter((offset) => offset < horizon)
	return [...offsets, horizon]
}

/**
 * The cohort table: one row per acquisition period and group, one column per key day. It is a
 * real table with a scroll region that takes keyboard focus, so it works on small screens and
 * from the keyboard.
 *
 * @param props the reported rows and the table's layout
 */
export function CohortTable({
	rows,
	period,
	horizon,
	minimumCohort,
	showGroup,
	groupLabel,
	locale,
	className,
}: CohortTableProps) {
	const offsets = shownOffsets(horizon)
	const scrollerRef = useRef<HTMLDivElement>(null)
	const edges = useScrollEdges(scrollerRef)
	return (
		<div
			ref={scrollerRef}
			role="region"
			aria-label="Cohort table"
			tabIndex={0}
			style={scrollEdgeFadeStyle(edges)}
			className={cn(
				"max-h-[70vh] overflow-auto focus-visible:outline-2 focus-visible:outline-ring",
				className
			)}
		>
			<Table containerClassName="overflow-visible">
				<caption className="sr-only">
					Share of each cohort still active on each day after its first day
				</caption>
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Period</TableHead>
						{showGroup && <TableHead scope="col">Group</TableHead>}
						<TableHead scope="col" className="text-right">
							Players
						</TableHead>
						{offsets.map((offset) => (
							<TableHead key={offset} scope="col" className="text-right">
								Day {offset}
							</TableHead>
						))}
					</TableRow>
				</TableHeader>
				<TableBody>
					{rows.map((row) => (
						<TableRow key={`${row.period_start}|${row.group}`}>
							<TableHead scope="row" className="font-medium whitespace-nowrap">
								{periodLabelOf(row.period_start, period, locale)}
							</TableHead>
							{showGroup && <TableCell>{groupLabel(row.group)}</TableCell>}
							<TableCell className="text-right tabular-nums">
								{row.entrants ?? "–"}
							</TableCell>
							{offsets.map((offset) => {
								const cell = cellAt(row, offset)
								if (cell === undefined) {
									return (
										<TableCell key={offset} className="text-right">
											–
										</TableCell>
									)
								}
								const content = cellContentOf(cell, minimumCohort, locale)
								return (
									<TableCell
										key={offset}
										className="text-right whitespace-nowrap tabular-nums"
										style={
											content.shade === undefined
												? undefined
												: {
														backgroundColor: `color-mix(in oklab, var(--chart-1) ${Math.round(content.shade * 45)}%, transparent)`,
													}
										}
									>
										{content.text}
										{content.note !== undefined && (
											<span className="sr-only">{content.note}</span>
										)}
									</TableCell>
								)
							})}
						</TableRow>
					))}
				</TableBody>
			</Table>
		</div>
	)
}
