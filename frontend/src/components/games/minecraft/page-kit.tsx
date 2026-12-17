import type { ReactNode } from "react"
import { Skeleton } from "@/components/ui/skeleton"
import { type FormatId, formatValue } from "@/lib/formats"
import { cn } from "cn"

/**
 * Layout pieces every Minecraft page is built from, styled like the dashboard panels so the pages
 * match the rest of the app. A page reads top to bottom: the header with its time control, the
 * headline stat cards, the main chart, secondary charts in equal-height rows, then tables.
 */

export const processingMessage =
	"Still processing. Check back in a few minutes."

export const playersDisabledMessage =
	"Player tracking is turned off for this project."

/**
 * Formats a figure, or a dash when it is unknown.
 *
 * @param value the figure, or null when unknown
 * @param format the format the figure uses
 * @param decimals the decimals to show
 * @param locale the page locale
 */
export function figure(
	value: number | null,
	format: FormatId,
	decimals: number,
	locale: string
): string {
	return value === null ? "–" : formatValue(value, format, decimals, locale)
}

export type StatItem = {
	label: string
	/** The formatted figure; a dash when unknown. */
	value: string
	/** A short line under the figure: its change, its time or what it is counted over. */
	detail?: ReactNode
	/** Shows the detail as a warning, such as a stale reading. */
	warn?: boolean
	/** The figure's query is still loading. */
	pending?: boolean
}

/**
 * A titled heading over a group of related panels.
 *
 * @param props.title the heading text
 */
export function SectionHeading({ title }: { title: string }) {
	return <h2 className="mt-2 text-sm font-medium">{title}</h2>
}

type PanelProps = {
	/** The panel title; a lead panel whose figures name it may leave it out. */
	title?: string
	/** The headline figures across the top of the page's lead panel. */
	figures?: ReactNode
	/** Controls on the right of the title, such as table filters. */
	action?: ReactNode
	children: ReactNode
	className?: string
}

/**
 * The one card of the Minecraft pages: a title bar over a 1px divider, then its content. Panels in
 * a grid row stretch to the row's height.
 */
function PanelFrame({
	title,
	figures,
	action,
	children,
	className,
}: PanelProps) {
	return (
		<section
			className={cn(
				"flex min-w-0 flex-col overflow-hidden rounded-xl border bg-card text-card-foreground",
				className
			)}
		>
			{figures}
			{title === undefined ? (
				<div className="h-4" />
			) : (
				<header className="flex min-h-12 flex-wrap items-center justify-between gap-x-3 gap-y-2 px-4 pt-3 pb-2">
					<h3 className="text-[13px] font-medium">{title}</h3>
					{action}
				</header>
			)}
			{children}
		</section>
	)
}

/**
 * A panel for a chart: the plot area has a fixed height, so every chart in a row lines up and
 * the loading, empty and error states keep that height too.
 *
 * @param props.size `main` for the page's lead chart, `default` for the rest
 */
export function ChartPanel({
	size = "default",
	...props
}: PanelProps & { size?: "main" | "default" }) {
	return (
		<PanelFrame {...props}>
			<div className={cn("px-4 pb-4", size === "main" ? "h-96" : "h-80")}>
				{props.children}
			</div>
		</PanelFrame>
	)
}

/**
 * A panel for a table: the table runs edge to edge under the title bar.
 */
export function TablePanel(props: PanelProps) {
	return (
		<PanelFrame {...props}>
			<div className="flex flex-1 flex-col">{props.children}</div>
		</PanelFrame>
	)
}

/**
 * A panel for a short list or facts, padded on every side.
 */
export function ListPanel(props: PanelProps) {
	return (
		<PanelFrame {...props}>
			<div className="flex flex-1 flex-col px-4 pb-4">{props.children}</div>
		</PanelFrame>
	)
}

/** Grid classes by column count; every row's panels share its height. */
const gridColumns = {
	2: "lg:grid-cols-2",
	3: "lg:grid-cols-3",
} as const

/**
 * A row grid of panels on the page's full width. It stacks on narrow screens.
 *
 * @param props.columns the columns on wide screens
 */
export function PanelGrid({
	columns,
	children,
}: {
	columns: 2 | 3
	children: ReactNode
}) {
	return (
		<div className={cn("grid items-stretch gap-4", gridColumns[columns])}>
			{children}
		</div>
	)
}

/** The page column: full width, one gap between every block. */
export function PageColumn({ children }: { children: ReactNode }) {
	return <div className="flex min-w-0 flex-col gap-4">{children}</div>
}

/**
 * Classes for a table inside a TablePanel: edge cells line up with the title and the last row has
 * no rule against the card border.
 */
export const panelTableClassName =
	"border-t [&_td:first-child]:pl-4 [&_td:last-child]:pr-4 [&_th:first-child]:pl-4 [&_th:last-child]:pr-4 [&_tbody_tr:last-child]:border-b-0"

/**
 * A list of facts: a label and its value per line.
 *
 * @param props.items the labels and their formatted values
 */
export function Facts({
	items,
}: {
	items: { label: string; value: ReactNode }[]
}) {
	return (
		<dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-6 gap-y-2.5 text-sm">
			{items.map((item) => (
				<div key={item.label} className="contents">
					<dt className="text-muted-foreground">{item.label}</dt>
					<dd className="truncate text-right font-medium tabular-nums">
						{item.value}
					</dd>
				</div>
			))}
		</dl>
	)
}

export type BarListRow = {
	key: string
	label: ReactNode
	/** Sizes the bar behind the row against the largest row; null draws none. */
	weight: number | null
	/** The figures on the right; the first reads in full colour, the rest muted. */
	cells: ReactNode[]
}

/**
 * Ranked rows with a bar behind each label, sized against the largest row, and a header that
 * names the label column and each figure column.
 *
 * @param props.header the label column's title, then one title per figure column
 * @param props.rows the rows in display order
 */
export function BarList({
	header,
	rows,
}: {
	header: [string, ...string[]]
	rows: BarListRow[]
}) {
	const [labelTitle, ...cellTitles] = header
	const largest = Math.max(1, ...rows.map((row) => row.weight ?? 0))
	return (
		<div className="flex flex-col gap-1 text-sm">
			<div className="flex justify-between gap-3 px-2 pb-1 text-xs text-muted-foreground">
				<span>{labelTitle}</span>
				<span className="flex gap-3">
					{cellTitles.map((title) => (
						<span key={title} className="w-16 text-right">
							{title}
						</span>
					))}
				</span>
			</div>
			{rows.map((row) => (
				<div
					key={row.key}
					className="relative flex items-center justify-between gap-3 overflow-hidden rounded-md px-2 py-1.5"
				>
					<div
						aria-hidden
						className="absolute inset-y-0 left-0 rounded-md bg-muted"
						style={{ width: `${((row.weight ?? 0) / largest) * 100}%` }}
					/>
					<span className="relative truncate">{row.label}</span>
					<span className="relative flex shrink-0 gap-3 tabular-nums">
						{row.cells.map((cell, index) => (
							<span
								key={cellTitles[index] ?? index}
								className={cn(
									"w-16 text-right",
									index > 0 && "text-muted-foreground"
								)}
							>
								{cell}
							</span>
						))}
					</span>
				</div>
			))}
		</div>
	)
}

/** Column classes by figure count for the figure bar. */
const figureColumns: Record<number, string> = {
	2: "grid-cols-2",
	3: "grid-cols-1 sm:grid-cols-3",
	4: "grid-cols-2 lg:grid-cols-4",
}

/**
 * The headline figures across the top of a lead panel, split by 1px rules. With `onSelect` each
 * figure is a tab that picks what the chart under it shows.
 *
 * @param props.items the figures, in reading order
 * @param props.selectedId the figure the chart shows, when the figures are tabs
 * @param props.onSelect picks a figure; without it the figures are plain text
 */
export function FigureBar({
	items,
	selectedId,
	onSelect,
}: {
	items: (StatItem & { id?: string })[]
	selectedId?: string
	onSelect?: (id: string) => void
}) {
	return (
		<div
			role={onSelect ? "tablist" : undefined}
			className={cn(
				"grid gap-px border-b bg-border",
				figureColumns[items.length]
			)}
		>
			{items.map((item) => {
				const id = item.id ?? item.label
				const selected = onSelect !== undefined && id === selectedId
				const content = (
					<>
						<span
							className={cn(
								"truncate text-[13px] font-medium",
								onSelect && !selected && "text-muted-foreground"
							)}
						>
							{item.label}
						</span>
						{item.pending ? (
							<Skeleton className="h-8 w-16" />
						) : (
							<span className="truncate text-2xl leading-8 font-medium tracking-[-0.01em] num">
								{item.value}
							</span>
						)}
						<span
							className={cn(
								"h-4 truncate text-xs",
								item.warn ? "text-destructive" : "text-muted-foreground"
							)}
						>
							{item.pending ? "" : item.detail}
						</span>
					</>
				)
				const cellClassName = "flex min-w-0 flex-col gap-1.5 bg-card px-4 py-3"
				return onSelect ? (
					<button
						key={id}
						type="button"
						role="tab"
						aria-selected={selected}
						onClick={() => onSelect(id)}
						className={cn(
							cellClassName,
							"text-left transition-colors outline-none hover:bg-muted/50 focus-visible:bg-muted/50",
							selected && "bg-muted hover:bg-muted focus-visible:bg-muted"
						)}
					>
						{content}
					</button>
				) : (
					<div key={id} className={cellClassName}>
						{content}
					</div>
				)
			})}
		</div>
	)
}
