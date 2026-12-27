import { ChevronDownIcon, ChevronRightIcon } from "lucide-react"
import { Fragment, type ReactNode, useState } from "react"
import { Button } from "@/components/ui/button"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { RowMenu } from "@/components/shared/row-menu"
import { type ResponsiveColumn, cardLayout } from "@/lib/responsive-table"
import { cn } from "cn"

type ResponsiveTableProps<TRow> = {
	rows: readonly TRow[]
	columns: ResponsiveColumn<TRow>[]
	rowKey: (row: TRow) => string
	/** Extra content shown under a row once the user expands it. Adds a chevron toggle to every row and card. */
	detail?: (row: TRow) => ReactNode
	/**
	 * Set when the table sits inside a `TablePanel`: the table drops its own border, rounding and background,
	 * and the cards become rows of a divided list.
	 */
	embedded?: boolean
	/** Classes for the table element, such as the edge padding a panel needs. */
	tableClassName?: string
	/** Screen-reader caption naming what the table lists. */
	caption?: string
	/**
	 * The click handler for a row, or undefined to leave it static. Clickable rows get a pointer cursor
	 * on both layouts.
	 */
	onRowClick?: (row: TRow) => (() => void) | undefined
} & (
	| { actions?: undefined; actionsLabel?: undefined }
	| {
			/**
			 * `DropdownMenuItem`s for one row, shown in a "⋮" menu in the last column and on each card. Returning
			 * null or undefined leaves that row without a menu.
			 */
			actions: (row: TRow) => ReactNode
			/** Accessible name of the row menu button; required with `actions` so the button is always labelled. */
			actionsLabel: (row: TRow) => string
	  }
)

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
	detail,
	embedded = false,
	tableClassName,
	caption,
	onRowClick,
}: ResponsiveTableProps<TRow>) {
	const { title, fields } = cardLayout(columns)
	const [expanded, setExpanded] = useState<ReadonlySet<string>>(new Set())

	function toggle(row: TRow) {
		const key = rowKey(row)
		setExpanded((current) => {
			const next = new Set(current)
			if (!next.delete(key)) {
				next.add(key)
			}
			return next
		})
	}

	function toggleButton(row: TRow) {
		const open = expanded.has(rowKey(row))
		const Chevron = open ? ChevronDownIcon : ChevronRightIcon
		return (
			<Button
				variant="ghost"
				size="icon-xs"
				aria-label={open ? "Hide details" : "Show details"}
				aria-expanded={open}
				onClick={(event) => {
					event.stopPropagation()
					toggle(row)
				}}
			>
				<Chevron />
			</Button>
		)
	}

	function menu(row: TRow) {
		if (!actions) {
			return null
		}
		const items = actions(row)
		if (items === null || items === undefined) {
			return null
		}
		return <RowMenu label={actionsLabel(row)}>{items}</RowMenu>
	}

	return (
		<>
			<div
				className={cn(
					"hidden md:block",
					!embedded && "overflow-hidden rounded-xl border bg-card"
				)}
			>
				<Table className={tableClassName}>
					{caption && <caption className="sr-only">{caption}</caption>}
					<TableHeader>
						<TableRow>
							{detail && <TableHead className="w-8" />}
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
						{rows.map((row) => {
							const handleRowClick = onRowClick?.(row)
							return (
								<Fragment key={rowKey(row)}>
									<TableRow
										className={cn(handleRowClick && "cursor-pointer")}
										onClick={handleRowClick}
									>
										{detail && <TableCell>{toggleButton(row)}</TableCell>}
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
									{detail && expanded.has(rowKey(row)) && (
										<TableRow>
											<TableCell />
											<TableCell
												colSpan={columns.length + (actions ? 1 : 0)}
												className="whitespace-normal"
											>
												{detail(row)}
											</TableCell>
										</TableRow>
									)}
								</Fragment>
							)
						})}
					</TableBody>
				</Table>
			</div>
			<ul
				className={cn(
					"flex flex-col md:hidden",
					embedded ? "divide-y border-t" : "gap-2"
				)}
			>
				{rows.map((row) => {
					const handleRowClick = onRowClick?.(row)
					return (
						<li
							key={rowKey(row)}
							onClick={handleRowClick}
							className={cn(
								"flex flex-col gap-2",
								embedded ? "px-4 py-3" : "rounded-xl border bg-card p-3",
								handleRowClick && "cursor-pointer"
							)}
						>
							<div className="flex items-center justify-between gap-2">
								<div className="min-w-0 flex-1 font-medium break-words">
									{title.cell(row)}
								</div>
								{detail && toggleButton(row)}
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
							{detail && expanded.has(rowKey(row)) && (
								<div className="border-t pt-2">{detail(row)}</div>
							)}
						</li>
					)
				})}
			</ul>
		</>
	)
}
