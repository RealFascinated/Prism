import { ArrowDownIcon, ArrowUpIcon } from "lucide-react"
import { useMemo, useState } from "react"
import { useLocale } from "@/components/locale-provider"
import { RenamePopover } from "@/components/rename-popover"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import type { PanelDisplay } from "@/lib/dashboards"
import {
	columnFormat,
	columnLabel,
	formatGroupValue,
	formatMetricValue,
} from "@/lib/display"
import {
	nextSort,
	sortRows,
	type TableData,
	type TableSort,
} from "@/lib/table-data"
import { thresholdClass } from "@/lib/thresholds"
import { cn } from "cn"

type PanelTableProps = {
	data: TableData
	display: PanelDisplay | undefined
	onRenameColumn?: (key: string, label: string) => void
}

/**
 * Keeps the first column visible while a wide table scrolls sideways inside its panel.
 * The cell needs an opaque background to cover the columns scrolling under it, so it
 * repeats the row hover tint (muted at 50% over card) instead of inheriting it.
 */
const stickyFirstColumn =
	"sticky left-0 z-[1] bg-card group-hover/row:bg-[color-mix(in_oklab,var(--card),var(--muted)_50%)]"

export function PanelTable({ data, display, onRenameColumn }: PanelTableProps) {
	const locale = useLocale()
	const [sort, setSort] = useState<TableSort>()
	const rows = useMemo(
		() => sortRows(data.rows, sort, locale),
		[data.rows, sort, locale]
	)
	return (
		<div className="flex min-h-0 flex-1 flex-col">
			<div className="min-h-0 flex-1 overflow-auto">
				<Table className="min-w-max" containerClassName="overflow-visible">
					<TableHeader className="sticky top-0 z-10 bg-card">
						<TableRow className="hover:bg-transparent">
							{data.columns.map((column, index) => {
								const label = columnLabel(column.key, display)
								const isMetric = column.type === "metric"
								const active = sort?.column === index
								return (
									<TableHead
										key={column.key}
										className={cn(
											isMetric && "text-right",
											index === 0 && stickyFirstColumn
										)}
										aria-sort={
											active
												? sort.direction === "asc"
													? "ascending"
													: "descending"
												: undefined
										}
									>
										<span
											className={cn(
												"inline-flex items-center gap-1",
												isMetric && "flex-row-reverse"
											)}
										>
											{onRenameColumn ? (
												<RenamePopover
													label={label}
													current={display?.columns?.[column.key]?.label ?? ""}
													onRename={(name) => onRenameColumn(column.key, name)}
												>
													<SortButton
														label={label}
														active={active}
														direction={sort?.direction}
														onClick={() =>
															setSort(nextSort(sort, index, column.type))
														}
													/>
												</RenamePopover>
											) : (
												<SortButton
													label={label}
													active={active}
													direction={sort?.direction}
													onClick={() =>
														setSort(nextSort(sort, index, column.type))
													}
												/>
											)}
										</span>
									</TableHead>
								)
							})}
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row, rowIndex) => (
							<TableRow key={rowIndex} className="group/row">
								{data.columns.map((column, index) => {
									const value = row[index]
									return column.type === "metric" ? (
										<TableCell
											key={column.key}
											className={cn(
												"text-right num",
												index === 0 && stickyFirstColumn,
												thresholdClass(
													typeof value === "number" ? value : null,
													display?.columns?.[column.key]?.thresholds
												)
											)}
										>
											{formatMetricValue(
												typeof value === "number" ? value : null,
												columnFormat(display, column.key),
												locale
											)}
										</TableCell>
									) : (
										<TableCell
											key={column.key}
											className={cn(index === 0 && stickyFirstColumn)}
										>
											{formatGroupValue(
												String(value ?? ""),
												display,
												column.key
											)}
										</TableCell>
									)
								})}
							</TableRow>
						))}
					</TableBody>
				</Table>
			</div>
		</div>
	)
}

type SortButtonProps = {
	label: string
	active: boolean
	direction: TableSort["direction"] | undefined
	onClick: () => void
}

function SortButton({ label, active, direction, onClick }: SortButtonProps) {
	return (
		<button
			type="button"
			className="inline-flex items-center gap-1 hover:text-foreground max-md:min-h-10 max-md:min-w-10"
			onClick={onClick}
		>
			{label}
			{active &&
				(direction === "asc" ? (
					<ArrowUpIcon className="size-3" />
				) : (
					<ArrowDownIcon className="size-3" />
				))}
		</button>
	)
}
