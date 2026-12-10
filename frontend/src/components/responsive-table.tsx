import { EllipsisVerticalIcon } from "lucide-react"
import type { ReactNode } from "react"
import { Button } from "@/components/ui/button"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { type ResponsiveColumn, cardLayout } from "@/lib/responsive-table"
import { cn } from "cn"

type ResponsiveTableProps<TRow> = {
	rows: TRow[]
	columns: ResponsiveColumn<TRow>[]
	rowKey: (row: TRow) => string
	/** `DropdownMenuItem`s for one row. Shown as a "⋮" menu in the last column and on each card. */
	actions?: (row: TRow) => ReactNode
	/** Accessible name of the row menu button. */
	actionsLabel?: (row: TRow) => string
}

/**
 * Tabular data that is a table from `md` up and a stack of cards below it: the primary column is the card
 * heading, the other columns become labelled fields and row actions collapse into one menu. Both layouts are
 * rendered and switched with CSS so server and client markup match.
 */
export function ResponsiveTable<TRow>({
	rows,
	columns,
	rowKey,
	actions,
	actionsLabel,
}: ResponsiveTableProps<TRow>) {
	const { title, fields } = cardLayout(columns)

	function menu(row: TRow) {
		if (!actions) {
			return null
		}
		return (
			<DropdownMenu>
				<DropdownMenuTrigger
					render={
						<Button
							variant="ghost"
							size="icon"
							className="max-md:size-10"
							aria-label={actionsLabel?.(row) ?? "TRow actions"}
						/>
					}
				>
					<EllipsisVerticalIcon />
				</DropdownMenuTrigger>
				<DropdownMenuContent align="end">{actions(row)}</DropdownMenuContent>
			</DropdownMenu>
		)
	}

	return (
		<>
			<div className="hidden overflow-hidden rounded-lg border bg-card md:block">
				<Table>
					<TableHeader>
						<TableRow>
							{columns.map((column) => (
								<TableHead
									key={column.key}
									className={cn(
										column.align === "right" && "text-right",
										column.className
									)}
								>
									{column.header}
								</TableHead>
							))}
							{actions && <TableHead className="w-10" />}
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={rowKey(row)}>
								{columns.map((column) => (
									<TableCell
										key={column.key}
										className={cn(
											column.align === "right" && "text-right",
											column.className
										)}
									>
										{column.cell(row)}
									</TableCell>
								))}
								{actions && (
									<TableCell className="text-right">{menu(row)}</TableCell>
								)}
							</TableRow>
						))}
					</TableBody>
				</Table>
			</div>
			<ul className="flex flex-col gap-2 md:hidden">
				{rows.map((row) => (
					<li
						key={rowKey(row)}
						className="flex flex-col gap-2 rounded-lg border bg-card p-3"
					>
						<div className="flex items-start justify-between gap-2">
							<div className="min-w-0 flex-1 font-medium break-words">
								{title.cell(row)}
							</div>
							{menu(row)}
						</div>
						{fields.length > 0 && (
							<dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
								{fields.map((field) => (
									<div key={field.key} className="contents">
										<dt className="text-muted-foreground">{field.header}</dt>
										<dd className="min-w-0 text-right break-words">
											{field.cell(row)}
										</dd>
									</div>
								))}
							</dl>
						)}
					</li>
				))}
			</ul>
		</>
	)
}
