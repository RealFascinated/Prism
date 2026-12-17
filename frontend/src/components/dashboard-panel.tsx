import { useQuery } from "@tanstack/react-query"
import { FitText } from "@/components/fit-text"
import { Hint } from "@/components/hint"
import { memo, useEffect, useMemo, useRef } from "react"
import {
	CopyIcon,
	EllipsisVerticalIcon,
	InfoIcon,
	Loader2Icon,
	PencilIcon,
	Trash2Icon,
} from "lucide-react"
import { Button } from "@/components/ui/button"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import { PanelFooter } from "@/components/panel-footer"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { Skeleton } from "@/components/ui/skeleton"
import { PanelTable } from "@/components/panel-table"
import { PieChart } from "@/components/pie-chart"
import { HeatmapChart } from "@/components/heatmap-chart"
import { ApiError, errorMessage } from "@/lib/api-error"
import { useLocale } from "@/components/locale-provider"
import {
	type DataPanel as PanelDefinition,
	defaultColorScale,
	defaultLegend,
	defaultStatReduction,
} from "@/lib/dashboards"
import { formatMetricValue, panelFormat, seriesName } from "@/lib/display"
import { changeTone, changeToneClass } from "@/lib/change-tone"
import { thresholdClass } from "@/lib/thresholds"
import { type PanelQueueing, panelQuery } from "@/lib/queries/analytics"
import { toPieData } from "@/lib/pie-data"
import { toHeatmapData } from "@/lib/heatmap-data"
import {
	finishedBucketCount,
	formatChange,
	showsComparison,
	statValue,
	undercountsWhileFilling,
} from "@/lib/stat"
import { toTableData } from "@/lib/table-data"
import { bucketSeconds } from "@/lib/time-series-range"
import type { TimeRange } from "@/lib/time-range"
import { usePanelVisibility } from "@/hooks/use-panel-visibility"
import { cn } from "cn"
import type { components } from "@/api/schema"

type QueryResponse = components["schemas"]["QueryResponse"]

type DashboardPanelProps = {
	projectId: string
	scopeKey: string
	panel: PanelDefinition
	timeRange: TimeRange
	variableValues: Record<string, string>
	refetchIntervalMs: number | false
	invalid?: boolean
	/** Handlers take the panel id so one stable object serves every panel. */
	editor?: {
		onEdit: (panelId: string) => void
		onDuplicate: (panelId: string) => void
		onDelete: (panelId: string) => void
		onRenameColumn: (panelId: string, key: string, label: string) => void
	}
}

function queryErrorMessage(error: unknown): string {
	if (error instanceof ApiError && error.code === "query_unavailable") {
		return "The query took too long. Try a shorter range."
	}
	if (
		error instanceof ApiError &&
		error.code === "aggregation_not_supported_for_kind"
	) {
		return `${error.message.charAt(0).toUpperCase()}${error.message.slice(1)}.`
	}
	return errorMessage(error)
}

type PanelHeaderProps = {
	panelId: string
	title: string
	description: string | undefined
	updating: boolean
	editor: DashboardPanelProps["editor"]
}

/** Memoised so a query state change in the panel does not rebuild the title tooltip and the edit menu. */
const PanelHeader = memo(function PanelTitleBar({
	panelId,
	title,
	description,
	updating,
	editor,
}: PanelHeaderProps) {
	return (
		<div
			className={cn(
				"flex shrink-0 items-center justify-between gap-2",
				editor && "panel-drag-handle cursor-grab active:cursor-grabbing"
			)}
		>
			<Hint content={title}>
				<h2 className="truncate text-[13px] leading-none font-medium">
					{title}
				</h2>
			</Hint>
			{updating && (
				<Loader2Icon
					className="size-3.5 shrink-0 animate-spin text-muted-foreground"
					aria-label="Updating"
				/>
			)}
			{description && (
				<Hint content={description} className="whitespace-pre-line">
					<button
						type="button"
						className="panel-no-drag flex shrink-0 items-center justify-center text-muted-foreground hover:text-foreground max-md:-m-3 max-md:size-10"
						aria-label="Panel description"
					>
						<InfoIcon className="size-3.5" />
					</button>
				</Hint>
			)}
			{editor && (
				<DropdownMenu>
					<DropdownMenuTrigger
						render={
							<Button
								variant="ghost"
								size="icon-xs"
								className="panel-no-drag absolute top-1 right-1 max-md:size-10 md:top-2 md:right-2"
								aria-label="Panel actions"
							/>
						}
					>
						<EllipsisVerticalIcon />
					</DropdownMenuTrigger>
					<DropdownMenuContent align="end">
						<DropdownMenuItem onClick={() => editor.onEdit(panelId)}>
							<PencilIcon />
							Edit
						</DropdownMenuItem>
						<DropdownMenuItem onClick={() => editor.onDuplicate(panelId)}>
							<CopyIcon />
							Duplicate
						</DropdownMenuItem>
						<DropdownMenuSeparator />
						<DropdownMenuItem
							variant="destructive"
							onClick={() => editor.onDelete(panelId)}
						>
							<Trash2Icon />
							Delete
						</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
			)}
		</div>
	)
})

/** Each panel runs its own query, so a slow or failing panel never affects the others. */
export const DashboardPanel = memo(function PanelCard({
	projectId,
	scopeKey,
	panel,
	timeRange,
	variableValues,
	refetchIntervalMs,
	invalid,
	editor,
}: DashboardPanelProps) {
	const autoRefresh = refetchIntervalMs !== false
	const { elementRef, visibleRef, visible } = usePanelVisibility(autoRefresh)
	const queueing = useMemo(
		() => ({ isVisible: () => visibleRef.current }),
		[visibleRef]
	)
	const activeIntervalMs = visible === false ? false : refetchIntervalMs
	const result = useQuery(
		panelQuery({
			projectId,
			scopeKey,
			panel,
			variableValues,
			timeRange,
			refetchIntervalMs: activeIntervalMs,
			queueing,
			previous: false,
		})
	)

	const latest = useRef(result)
	latest.current = result
	const wasHidden = useRef(false)
	useEffect(() => {
		if (visible === false) {
			wasHidden.current = true
		} else if (visible && wasHidden.current && refetchIntervalMs !== false) {
			wasHidden.current = false
			if (Date.now() - latest.current.dataUpdatedAt >= refetchIntervalMs) {
				void latest.current.refetch()
			}
		}
	}, [visible, refetchIntervalMs])

	const response = result.data?.data
	const updating = result.isPlaceholderData

	return (
		<section
			ref={elementRef}
			className={cn(
				"relative isolate flex h-full min-h-0 flex-col gap-2 overflow-hidden rounded-xl border bg-card p-3",
				invalid && "border-destructive ring-1 ring-destructive"
			)}
		>
			<PanelHeader
				panelId={panel.id}
				title={panel.title}
				description={panel.description}
				updating={updating}
				editor={editor}
			/>
			<div
				className={cn(
					"[container-type:size] flex min-h-0 flex-1 flex-col overflow-hidden transition-opacity",
					updating && "opacity-60"
				)}
			>
				{result.isPending && <Skeleton className="size-full min-h-16" />}
				{result.isError && (
					<p
						role="alert"
						className="m-auto text-center text-sm text-destructive"
					>
						{queryErrorMessage(result.error)}
					</p>
				)}
				{result.data &&
					response &&
					(panel.type === "stat" ? (
						<StatPanel
							panel={panel}
							response={response}
							projectId={projectId}
							scopeKey={scopeKey}
							variableValues={variableValues}
							timeRange={timeRange}
							refetchIntervalMs={activeIntervalMs}
							queueing={queueing}
							rangeEndSeconds={result.data.rangeEndSeconds}
							elapsedMs={result.data.data.elapsed_ms}
							updatedAt={result.dataUpdatedAt}
						/>
					) : (
						<PanelBody
							panel={panel}
							response={response}
							rangeStartSeconds={result.data.rangeStartSeconds}
							rangeEndSeconds={result.data.rangeEndSeconds}
							elapsedMs={result.data.data.elapsed_ms}
							updatedAt={result.dataUpdatedAt}
							editor={editor}
						/>
					))}
			</div>
		</section>
	)
})

type PanelBodyProps = {
	panel: PanelDefinition
	response: QueryResponse
	rangeStartSeconds: number
	rangeEndSeconds: number
	elapsedMs: number
	updatedAt: number
	editor: DashboardPanelProps["editor"]
}

const PanelBody = memo(function PanelContent({
	panel,
	response,
	rangeStartSeconds,
	rangeEndSeconds,
	elapsedMs,
	updatedAt,
	editor,
}: PanelBodyProps) {
	const locale = useLocale()
	const onRenameColumn = useMemo(
		() =>
			editor
				? (key: string, label: string) =>
						editor.onRenameColumn(panel.id, key, label)
				: undefined,
		[editor, panel.id]
	)
	const aggregation = panel.query.aggregation
	const emptyText =
		panel.query.source === "metrics"
			? "No data in this time range."
			: "No events in this time range."
	const series = useMemo(() => response.series ?? [], [response.series])
	const isTable = response.columns !== undefined
	const display = panel.display
	const timestamps = useMemo(
		() => response.timestamps ?? [],
		[response.timestamps]
	)
	const chartSeries = useMemo(
		() =>
			series.map((entry) => ({
				name: seriesName(
					entry.group,
					display,
					panel.query.metric,
					entry.metric
				),
				values: entry.values,
			})),
		[series, display, panel.query.metric]
	)
	const partialBucket =
		undercountsWhileFilling(panel.query) &&
		finishedBucketCount(timestamps, rangeEndSeconds) < timestamps.length
			? timestamps.length - 1
			: undefined
	const chartFormat = useMemo(
		() =>
			display?.format || display?.decimals !== undefined
				? panelFormat(display)
				: undefined,
		[display]
	)

	if (response.coverage?.status === "building") {
		return (
			<p className="m-auto text-sm text-muted-foreground">
				Results appear once the actor history is built.
			</p>
		)
	}
	if (panel.type === "table") {
		const data = toTableData(response, aggregation)
		if (data.rows.length === 0) {
			return <p className="m-auto text-sm text-muted-foreground">{emptyText}</p>
		}
		const rowCount = data.rows.length
		const rowSummary = `${rowCount} ${rowCount === 1 ? "row" : "rows"}`
		return (
			<>
				<PanelTable
					data={data}
					display={panel.display}
					onRenameColumn={onRenameColumn}
				/>
				<PanelFooter
					summary={
						data.truncated
							? `${rowSummary} · Showing first ${rowCount} of ${data.totalRows} rows`
							: rowSummary
					}
					coverage={response.coverage}
					elapsedMs={elapsedMs}
					updatedAt={updatedAt}
				/>
			</>
		)
	}
	if (panel.type === "pie") {
		const { slices, hiddenRows, truncated, totalRows } = toPieData(
			toTableData(response, aggregation),
			display,
			panel.query.metrics?.at(0)?.aggregation
		)
		if (slices.length === 0) {
			return <p className="m-auto text-sm text-muted-foreground">{emptyText}</p>
		}
		return (
			<>
				<div className="flex min-h-0 flex-1 flex-col">
					<PieChart
						className="h-auto flex-1"
						slices={slices}
						donut={display?.donut ?? true}
						legend={display?.legend ?? defaultLegend("pie")}
						showValues={display?.show_values}
						format={chartFormat}
						locale={locale}
					/>
				</div>
				<PanelFooter
					coverage={response.coverage}
					summary={[
						`${slices.length} ${slices.length === 1 ? "slice" : "slices"}`,
						hiddenRows > 0 ? `${hiddenRows} not shown` : null,
						truncated
							? `Only the first groups of ${totalRows} are included`
							: null,
					]
						.filter(Boolean)
						.join(" · ")}
					elapsedMs={elapsedMs}
					updatedAt={updatedAt}
				/>
			</>
		)
	}
	if (panel.type === "heatmap") {
		const heatmap = toHeatmapData(response)
		if (!heatmap) {
			return <p className="m-auto text-sm text-muted-foreground">{emptyText}</p>
		}
		const columns = heatmap.bounds.length - 1
		return (
			<>
				<div className="flex min-h-0 flex-1 flex-col">
					<HeatmapChart
						className="h-auto flex-1"
						data={heatmap}
						colorScale={display?.color_scale ?? defaultColorScale}
						format={chartFormat}
						locale={locale}
					/>
				</div>
				<PanelFooter
					summary={`${heatmap.timestamps.length} time ${heatmap.timestamps.length === 1 ? "bucket" : "buckets"} · ${columns} value ${columns === 1 ? "range" : "ranges"}`}
					coverage={response.coverage}
					elapsedMs={elapsedMs}
					updatedAt={updatedAt}
				/>
			</>
		)
	}
	if (isTable || series.length === 0) {
		return (
			<p className="m-auto text-sm text-muted-foreground">
				{isTable ? "Columns are only available in table panels." : emptyText}
			</p>
		)
	}
	return (
		<>
			<div className="flex min-h-0 flex-1 flex-col">
				<TimeSeriesChart
					className="h-auto flex-1"
					type={panel.type === "bar" ? "bar" : "line"}
					yAxis={display?.y_axis}
					legend={display?.legend ?? defaultLegend(panel.type)}
					smooth={display?.smooth}
					format={chartFormat}
					locale={locale}
					timestamps={timestamps}
					bucketSeconds={bucketSeconds(
						timestamps,
						Date.parse(response.from) / 1000,
						Date.parse(response.to) / 1000
					)}
					from={rangeStartSeconds}
					to={rangeEndSeconds}
					series={chartSeries}
					partialBucket={partialBucket}
				/>
			</div>
			<PanelFooter
				summary={
					response.truncated
						? `Showing ${series.length} of ${response.total_rows} series, the highest first`
						: `${series.length} series`
				}
				coverage={response.coverage}
				elapsedMs={elapsedMs}
				updatedAt={updatedAt}
			/>
		</>
	)
})

type StatPanelProps = {
	panel: PanelDefinition
	response: QueryResponse
	rangeEndSeconds: number
	elapsedMs: number
	updatedAt: number
	projectId: string
	scopeKey: string
	variableValues: Record<string, string>
	timeRange: TimeRange
	refetchIntervalMs: number | false
	queueing: PanelQueueing
}

/** Owns the previous-period query, so only stat panels that show a change ever run it. */
const StatPanel = memo(function StatContent({
	panel,
	response,
	rangeEndSeconds,
	elapsedMs,
	updatedAt,
	projectId,
	scopeKey,
	variableValues,
	timeRange,
	refetchIntervalMs,
	queueing,
}: StatPanelProps) {
	const locale = useLocale()
	const reduce = panel.display?.reduce ?? defaultStatReduction
	const comparing = showsComparison(reduce)
	const previousResult = useQuery({
		...panelQuery({
			projectId,
			scopeKey,
			panel,
			variableValues,
			timeRange,
			refetchIntervalMs,
			queueing,
			previous: true,
		}),
		enabled: comparing,
	})
	const previous = previousResult.data?.data
	const format = panelFormat(panel.display)
	const thresholds = panel.display?.thresholds
	const current = statValue(
		response,
		reduce,
		undercountsWhileFilling(panel.query) ? rangeEndSeconds : undefined
	)
	const previousValue =
		previous && comparing ? statValue(previous, reduce) : null
	const change = formatChange(current, previousValue)
	return (
		<>
			<div className="flex min-h-0 flex-1 flex-col overflow-hidden">
				<div className="m-auto flex min-h-0 w-full flex-col items-center gap-1 overflow-hidden">
					<FitText
						className={cn(
							"leading-tight font-medium tracking-[-0.01em] num [--fit-size:clamp(1rem,min(30cqh,18cqw),2.25rem)]",
							thresholdClass(current, thresholds)
						)}
					>
						{formatMetricValue(current, format, locale)}
					</FitText>
					{change !== null && (
						<span
							className={cn(
								"text-xs num",
								changeToneClass[changeTone(current, previousValue)]
							)}
						>
							{change} vs previous period
						</span>
					)}
				</div>
			</div>
			<PanelFooter
				coverage={response.coverage}
				elapsedMs={elapsedMs}
				updatedAt={updatedAt}
			/>
		</>
	)
})
