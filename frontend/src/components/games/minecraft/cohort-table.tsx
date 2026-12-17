import { cn } from "cn"
import { formatDate } from "@/lib/format"
import { formatValue } from "@/lib/formats"
import {
	type CohortMatrixRow,
	type CohortPeriod,
	cellAt,
	classifyCohortCell,
	cohortPeriodEnd,
} from "@/lib/cohort-table"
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
	/** What a screen reader announces with the text, for cells that have no rate. */
	note?: string
}

/**
 * The text of one cell. A rate shows as a percentage, a measured zero as 0%, an open window as
 * Pending, and anything without a rate as a dash that says why.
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
			}
		case "pending":
		case "immature":
			return { text: "Pending" }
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

/**
 * The cohort table: one row per acquisition period and group, one column per day offset. It is a
 * real table with a scroll region that takes keyboard focus, so it works on small screens and
 * from the keyboard. The first column stays in view while the days scroll.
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
	const offsets = Array.from({ length: horizon + 1 }, (_, offset) => offset)
	return (
		<div
			role="region"
			aria-label="Cohort table"
			tabIndex={0}
			className={cn(
				"max-h-[70vh] overflow-auto rounded-md border focus-visible:outline-2 focus-visible:outline-ring",
				className
			)}
		>
			<Table>
				<caption className="sr-only">
					Share of each cohort still active on each day after its first day
				</caption>
				<TableHeader>
					<TableRow>
						<TableHead scope="col" className="sticky left-0 z-10 bg-card">
							Period
						</TableHead>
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
							<TableHead
								scope="row"
								className="sticky left-0 z-10 bg-card font-medium whitespace-nowrap"
							>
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
