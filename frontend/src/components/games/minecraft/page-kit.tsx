import { isValidElement, type ReactNode } from "react"
import { Globe } from "lucide-react"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { type FormatId, formatValue } from "@/lib/format/formats"
import flagCodes from "@/lib/games/flag-codes.json"
import { countryName } from "@/lib/games/game-values"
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

const countriesWithFlags = new Set(flagCodes)

/**
 * A country's name with its flag, or a globe when no flag exists for the code.
 *
 * @param props.code the ISO country code
 * @param props.locale the page locale the name is written in
 */
export function CountryLabel({
	code,
	locale,
}: {
	code: string
	locale: string
}) {
	return (
		<span className="flex min-w-0 items-center gap-2">
			{countriesWithFlags.has(code) ? (
				<img
					src={`/flags/${code.toLowerCase()}.svg`}
					alt=""
					width={20}
					height={15}
					className="shrink-0 rounded-sm ring-1 ring-foreground/10"
				/>
			) : (
				<Globe aria-hidden className="h-4 w-5 shrink-0 text-muted-foreground" />
			)}
			<span className="truncate">{countryName(code, locale)}</span>
		</span>
	)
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
	const plotClassName = cn("px-4 pb-4", size === "main" ? "h-96" : "h-80")
	const figures = props.figures
	if (isValidElement<FigureBarProps>(figures) && figures.type === FigureBar) {
		const { items, selectedId, onSelect } = figures.props
		if (onSelect !== undefined) {
			const activeId = selectedId ?? items[0]?.id ?? items[0]?.label
			return (
				<Tabs
					className="min-w-0"
					value={activeId}
					onValueChange={(value) => onSelect(String(value))}
				>
					<PanelFrame {...props}>
						{items.map((item) => {
							const id = item.id ?? item.label
							return (
								<TabsContent
									key={id}
									value={id}
									keepMounted
									className={cn(
										plotClassName,
										"flex-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset"
									)}
								>
									{id === activeId ? props.children : null}
								</TabsContent>
							)
						})}
					</PanelFrame>
				</Tabs>
			)
		}
	}
	return (
		<PanelFrame {...props}>
			<div className={plotClassName}>{props.children}</div>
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
 * @param props.valuePlacement `edge` (default) pins values to the panel's right edge; `beside` sets
 * each value right after its label, for panels narrower than their facts
 */
export function Facts({
	items,
	valuePlacement = "edge",
}: {
	items: { label: string; value: ReactNode }[]
	valuePlacement?: "edge" | "beside"
}) {
	const beside = valuePlacement === "beside"
	return (
		<dl
			className={cn(
				"grid items-baseline gap-x-6 gap-y-2.5 text-sm",
				beside
					? "grid-cols-[auto_minmax(0,max-content)]"
					: "grid-cols-[auto_1fr]"
			)}
		>
			{items.map((item) => (
				<div key={item.label} className="contents">
					<dt className="text-muted-foreground">{item.label}</dt>
					<dd
						className={cn(
							"truncate font-medium tabular-nums",
							beside ? "text-left" : "text-right"
						)}
					>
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
	3: "grid-cols-3",
	4: "grid-cols-2 lg:grid-cols-4",
}

type FigureBarProps = {
	items: (StatItem & { id?: string })[]
	selectedId?: string
	onSelect?: (id: string) => void
}

/**
 * The headline figures across the top of a lead panel, split by 1px rules. Passing `onSelect`
 * makes the figures tabs for the enclosing ChartPanel.
 */
export function FigureBar({ items, onSelect }: FigureBarProps) {
	const stripClassName = cn(
		"grid gap-px border-b bg-border",
		figureColumns[items.length]
	)
	const cellClassName =
		"flex min-w-0 flex-col items-start gap-1 bg-card px-2.5 py-2 text-left sm:gap-1.5 sm:px-4 sm:py-3"
	const cells = items.map((item) => {
		const id = item.id ?? item.label
		const content = (
			<>
				<span className="text-xs leading-tight font-medium whitespace-normal sm:text-[13px]">
					{item.label}
				</span>
				{item.pending ? (
					<span className="flex h-8 w-full items-center">
						<span
							aria-hidden
							className="h-4 w-12 rounded-sm bg-muted-foreground/20 motion-safe:animate-pulse"
						/>
						<span className="sr-only">Loading…</span>
					</span>
				) : (
					<span className="max-w-full truncate text-xl leading-8 font-medium tracking-[-0.01em] num sm:text-2xl">
						{item.value}
					</span>
				)}
				{!item.pending && item.detail && (
					<span
						className={cn(
							"text-xs whitespace-normal",
							item.warn ? "text-destructive" : "text-muted-foreground"
						)}
					>
						{item.detail}
					</span>
				)}
			</>
		)
		return onSelect ? (
			<TabsTrigger
				key={id}
				value={id}
				className={cn(
					cellClassName,
					"h-full justify-start rounded-none border-0 font-normal focus-visible:z-10 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset max-md:px-2.5 data-active:bg-muted dark:data-active:bg-muted"
				)}
			>
				{content}
			</TabsTrigger>
		) : (
			<div key={id} className={cellClassName}>
				{content}
			</div>
		)
	})
	return onSelect ? (
		<TabsList
			aria-label="Chart metric"
			activateOnFocus
			className={cn(
				stripClassName,
				"w-full items-stretch rounded-none p-0 group-data-horizontal/tabs:h-auto max-md:group-data-horizontal/tabs:h-auto"
			)}
		>
			{cells}
		</TabsList>
	) : (
		<div className={stripClassName}>{cells}</div>
	)
}
