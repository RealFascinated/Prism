import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import type { SeriesSummary } from "@/lib/game-values"

export type SummaryRow = {
	label: string
	summary: SeriesSummary
}

type SummaryTableProps = {
	/** Header of the first column, such as the metric or server name. */
	label: string
	rows: readonly SummaryRow[]
	/** Formats a figure in the series' own unit; a null figure is shown as an unknown dash. */
	formatValue: (value: number) => string
}

const unknownFigure = "–"

/**
 * Now, peak, low, median and change of each series, beside the page's main chart. Unknown
 * figures show as a dash, never as zero.
 */
export function SummaryTable({ label, rows, formatValue }: SummaryTableProps) {
	const formatFigure = (value: number | null) =>
		value === null ? unknownFigure : formatValue(value)
	return (
		<Table>
			<TableHeader>
				<TableRow>
					<TableHead>{label}</TableHead>
					<TableHead className="text-right">Now</TableHead>
					<TableHead className="text-right">Peak</TableHead>
					<TableHead className="text-right">Low</TableHead>
					<TableHead className="text-right">Median</TableHead>
					<TableHead className="text-right">Change</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map((row) => (
					<TableRow key={row.label}>
						<TableCell>{row.label}</TableCell>
						<TableCell className="text-right tabular-nums">
							{formatFigure(row.summary.now)}
						</TableCell>
						<TableCell className="text-right tabular-nums">
							{formatFigure(row.summary.peak)}
						</TableCell>
						<TableCell className="text-right tabular-nums">
							{formatFigure(row.summary.low)}
						</TableCell>
						<TableCell className="text-right tabular-nums">
							{formatFigure(row.summary.median)}
						</TableCell>
						<TableCell className="text-right tabular-nums">
							{row.summary.change ?? unknownFigure}
						</TableCell>
					</TableRow>
				))}
			</TableBody>
		</Table>
	)
}
