import type { ECharts, EChartsCoreOption } from "echarts/core"
import { useEffect, useRef, useState } from "react"
import { cn } from "cn"
import {
	bindLegendStrikethrough,
	buildLegendOption,
	chartGridInset,
	legendHeight,
	legendRightWidth,
	escapeHtml,
	readToken,
	rgba,
	seriesPalette,
} from "@/lib/chart-theme"
import type { LegendPosition } from "@/lib/dashboards"
import type { ValueFormat } from "@/lib/display"
import { formatTooltipTime } from "@/lib/format"
import { formatValue } from "@/lib/formats"
import { barWidthPixels } from "@/lib/bar-width"
import {
	capTooltipRows,
	isWithinSnapReach,
	pickHoveredSeries,
	populatedPoints,
	stackSpans,
} from "@/lib/time-series-points"
import { chartRange } from "@/lib/time-series-range"
import {
	claimTooltip,
	registerTooltipChart,
} from "@/lib/chart-tooltip-registry"
import { attachTouchTooltip, isCoarsePointer } from "@/lib/touch-tooltip"
import { getVisibleViewport, placeTooltip } from "@/lib/tooltip-layout"

/** One line or bar series; `values` lines up with the chart's `timestamps`. */
export type TimeSeries = {
	name: string
	values: (number | null)[]
}

type TimeSeriesChartProps = {
	/** Bucket starts in epoch seconds. */
	timestamps: number[]
	/** Width of one bucket in seconds. */
	bucketSeconds: number
	/** Requested range in epoch seconds; the x axis follows it when it holds fewer than two buckets. */
	from: number
	to: number
	series: TimeSeries[]
	type?: "line" | "bar"
	className?: string
	/** Charts with the same group mirror the pointer line and dots; only the hovered chart shows a tooltip. */
	crosshairGroup?: string
	/** Fixed ends of the value axis; an end left out fits the data (bars always reach 0). */
	yAxis?: { min?: number; max?: number }
	/** Where the legend sits; it is dropped for a single series and when the panel is too short. */
	legend: LegendPosition
	/** Format of axis labels and tooltip values; without one the axis is abbreviated (1.2K) and tooltips show plain numbers. */
	format?: ValueFormat
	locale: string
}

type Pointer = { x: number; y: number }

type TooltipParam = {
	value?: [number, number | null]
}

/** Below these container heights the legend, then the x-axis labels, are dropped so the plot never overflows. */
const legendMinHeight = 160
const axisLabelsMinHeight = 96

function buildOption(
	{
		timestamps,
		bucketSeconds,
		from,
		to,
		series,
		type = "line",
		yAxis,
		format,
		locale,
	}: TimeSeriesChartProps,
	legendPlacement: "top" | "bottom" | "right" | undefined,
	showXLabels: boolean,
	isTooltipAllowed: () => boolean,
	chart: ECharts,
	getPointer: () => Pointer | undefined
): EChartsCoreOption {
	const foreground = rgba(readToken("--foreground"))
	const muted = rgba(readToken("--muted-foreground"))
	const border = readToken("--border")
	const card = rgba(readToken("--card"))
	const palette = seriesPalette(series.length)
	const gridColor = rgba(border, 0.6)
	const filled = type === "line" && series.length === 1
	const stacked = type === "bar" && series.length > 1
	const formatTooltip = (value: number) =>
		formatValue(value, format?.id ?? "number", format?.decimals, locale)
	const range = chartRange(timestamps, bucketSeconds, from, to)
	const bucketByMillis = new Map(
		range.positions.map((position, bucket) => [position * 1000, bucket])
	)

	const spanSeconds =
		range.min === undefined || range.max === undefined
			? 0
			: range.max - range.min
	const barWidth = barWidthPixels(
		chart.getWidth() - 2 * chartGridInset,
		spanSeconds,
		bucketSeconds
	)

	return {
		color: palette.map((color) => rgba(color)),
		backgroundColor: "transparent",
		textStyle: { color: muted, fontFamily: "inherit", fontSize: 12 },
		animation: false,
		grid: {
			left: chartGridInset,
			right:
				legendPlacement === "right"
					? legendRightWidth + chartGridInset
					: chartGridInset,
			top: legendPlacement === "top" ? legendHeight : chartGridInset,
			bottom:
				legendPlacement === "bottom"
					? legendHeight + chartGridInset
					: chartGridInset,
			outerBoundsMode: "same",
			outerBoundsContain: "axisLabel",
		},
		tooltip: {
			trigger: "axis",
			// Touch shows the tooltip from classified gestures (attachTouchTooltip), never from raw touch events.
			triggerOn: isCoarsePointer() ? "none" : "mousemove|click",
			// Only touch can scroll a long list; with a mouse the tooltip must not trap the pointer.
			enterable: isCoarsePointer(),
			appendTo: () => document.body,
			position: (
				point: [number, number],
				_params: unknown,
				_element: unknown,
				_rect: unknown,
				size: { contentSize: [number, number] }
			) => {
				const bounds = chart.getDom().getBoundingClientRect()
				const placed = placeTooltip(
					{ x: bounds.left + point[0], y: bounds.top + point[1] },
					{ width: size.contentSize[0], height: size.contentSize[1] },
					getVisibleViewport(),
					isCoarsePointer() ? "above" : "side"
				)
				return [placed.x - bounds.left, placed.y - bounds.top]
			},
			padding: 0,
			backgroundColor: "transparent",
			borderWidth: 0,
			extraCssText: "box-shadow: none;",
			axisPointer: {
				type: type === "bar" ? "shadow" : "line",
				lineStyle: { color: rgba(border, 0.9), width: 1 },
				shadowStyle: { color: rgba(border, 0.35) },
			},
			formatter: (params: TooltipParam | TooltipParam[]) => {
				if (!isTooltipAllowed()) {
					return ""
				}
				const snappedAt = (Array.isArray(params) ? params : [params])[0]
					?.value?.[0]
				const bucket =
					snappedAt == null ? undefined : bucketByMillis.get(snappedAt)
				if (snappedAt == null || bucket == null) {
					return ""
				}
				const pointer = getPointer()
				const pointX = chart.convertToPixel({ xAxisIndex: 0 }, snappedAt)
				if (pointer !== undefined && typeof pointX === "number") {
					const bucketPixels =
						chart.convertToPixel(
							{ xAxisIndex: 0 },
							snappedAt + bucketSeconds * 1000
						) - pointX
					if (!isWithinSnapReach(Math.abs(pointer.x - pointX), bucketPixels)) {
						return ""
					}
				}
				claimTooltip(chart)
				const rows = series
					.map((entry, index) => ({
						seriesName: entry.name,
						color: palette[index],
						value: entry.values[bucket] ?? null,
						seriesIndex: index,
					}))
					.filter(
						(row): row is typeof row & { value: number } => row.value != null
					)
				if (rows.length === 0) {
					return ""
				}
				rows.sort((first, second) => second.value - first.value)
				let hoveredIndex: number | undefined
				if (rows.length > 1 && pointer !== undefined) {
					const spans = stacked
						? stackSpans(series.map((entry) => entry.values[bucket] ?? null))
						: undefined
					const toPixel = (value: number) => {
						const pixel = chart.convertToPixel({ yAxisIndex: 0 }, value)
						return typeof pixel === "number" ? pixel : Number.NaN
					}
					hoveredIndex = pickHoveredSeries(
						rows.map((candidate) => {
							const span = spans?.[candidate.seriesIndex]
							return {
								seriesIndex: candidate.seriesIndex,
								top: toPixel(span ? span[1] : candidate.value),
								bottom: toPixel(span ? span[0] : candidate.value),
							}
						}),
						pointer.y
					)
				}
				const { shown, hidden } = capTooltipRows(rows, hoveredIndex)
				const body =
					shown
						.map((row) => {
							const highlighted = row.seriesIndex === hoveredIndex
							return (
								`<div style="display:flex;align-items:center;gap:8px;padding:2px 0">` +
								`<span style="width:8px;height:8px;flex-shrink:0;border-radius:50%;background:${rgba(row.color)}"></span>` +
								`<span style="color:${highlighted ? foreground : muted};font-weight:${highlighted ? 600 : 400};white-space:nowrap;overflow:hidden;text-overflow:ellipsis;min-width:0;max-width:min(420px,60vw)">${escapeHtml(row.seriesName)}</span>` +
								`<span style="margin-left:auto;padding-left:12px;font-weight:${highlighted ? 700 : 500};white-space:nowrap;font-variant-numeric:tabular-nums">${formatTooltip(row.value)}</span></div>`
							)
						})
						.join("") +
					(hidden > 0
						? `<div style="padding:2px 0;color:${muted}">+${hidden} more</div>`
						: "")
				return (
					`<div style="box-sizing:border-box;display:flex;flex-direction:column;min-width:140px;max-width:calc(100vw - 16px);max-height:calc(100vh - 16px);border:1px solid ${rgba(border)};border-radius:var(--radius-md);background:${card};color:${foreground};padding:8px 10px;font-size:12px;line-height:1.4;box-shadow:0 4px 12px rgba(0,0,0,0.12)">` +
					`<div style="flex-shrink:0;margin-bottom:4px;font-weight:500">${formatTooltipTime(timestamps[bucket] * 1000, locale)}</div>` +
					`<div style="min-height:0;overflow-y:auto;overscroll-behavior:contain">${body}</div>` +
					`</div>`
				)
			},
		},
		legend: buildLegendOption(legendPlacement !== undefined, legendPlacement),
		useUTC: true,
		xAxis: {
			type: "time",
			// Pinned so dropping empty buckets from the data doesn't shrink the visible range.
			min: range.min === undefined ? undefined : range.min * 1000,
			max: range.max === undefined ? undefined : range.max * 1000,
			axisLine: { show: false },
			axisTick: {
				show: showXLabels,
				lineStyle: { color: rgba(border) },
				length: 4,
			},
			axisLabel: {
				show: showXLabels,
				color: muted,
				hideOverlap: true,
				alignMinLabel: "left",
				alignMaxLabel: "right",
				margin: 10,
				formatter: {
					year: "{yyyy}",
					month: "{MMM}",
					day: "{MMM} {d}",
					hour: "{HH}:{mm}",
					minute: "{HH}:{mm}",
					second: "{HH}:{mm}:{ss}",
					millisecond: "{HH}:{mm}:{ss}",
				},
			},
			splitLine: { show: true, lineStyle: { color: rgba(border, 0.35) } },
		},
		yAxis: {
			type: "value",
			// Lines fit the data (scale); bars keep 0 in view unless a minimum is set.
			scale: type === "line",
			min: yAxis?.min ?? (type === "line" ? undefined : 0),
			max: yAxis?.max,
			axisLine: { show: false },
			axisTick: { show: false },
			axisLabel: {
				color: muted,
				margin: 8,
				formatter: (value: number) =>
					formatValue(value, format?.id ?? "short", format?.decimals, locale),
			},
			splitLine: { lineStyle: { color: gridColor } },
		},
		series: series.map((entry, index) => {
			const color = palette[index]
			return {
				name: entry.name,
				type,
				stack: stacked ? "total" : undefined,
				showSymbol: type === "line",
				symbol: "circle",
				symbolSize: 6,
				lineStyle: { width: 2, color: rgba(color) },
				itemStyle: {
					color: rgba(color),
					...(type === "bar" && !stacked ? { borderRadius: [2, 2, 0, 0] } : {}),
				},
				areaStyle: filled
					? {
							color: {
								type: "linear",
								x: 0,
								y: 0,
								x2: 0,
								y2: 1,
								colorStops: [
									{ offset: 0, color: rgba(color, 0.22) },
									{ offset: 1, color: rgba(color, 0) },
								],
							},
						}
					: undefined,
				barWidth: type === "bar" ? barWidth : undefined,
				emphasis: { focus: "series" },
				data:
					type === "bar"
						? range.positions.map((position, bucket) => [
								position * 1000,
								entry.values[bucket] ?? null,
							])
						: populatedPoints(range.positions, entry.values).map((point) =>
								point.isolated
									? point.value
									: {
											value: point.value,
											itemStyle: { opacity: 0 },
											emphasis: { itemStyle: { opacity: 1 } },
										}
							),
			}
		}),
	}
}

/** Charts currently in each crosshair group; the group is disconnected when its last chart goes. */
const crosshairMembers = new Map<string, number>()

/**
 * ECharts is loaded in the browser only, so server rendering outputs just the
 * empty container. The time axis shows the browser's timezone.
 */
export function TimeSeriesChart(props: TimeSeriesChartProps) {
	const { className, crosshairGroup } = props
	const containerRef = useRef<HTMLDivElement>(null)
	const chartRef = useRef<ECharts | null>(null)
	const hoveredRef = useRef(false)
	const pointerRef = useRef<Pointer | undefined>(undefined)
	const [ready, setReady] = useState(false)
	const [themeVersion, setThemeVersion] = useState(0)
	const [height, setHeight] = useState(Number.POSITIVE_INFINITY)
	const legendPlacement =
		props.series.length > 1 &&
		props.legend !== "hidden" &&
		(props.legend === "right" || height >= legendMinHeight)
			? props.legend
			: undefined
	const showXLabels = height >= axisLabelsMinHeight

	useEffect(() => {
		const container = containerRef.current
		if (!container) {
			return
		}
		const abortController = new AbortController()
		let resizeObserver: ResizeObserver | undefined
		let unregisterTooltip: (() => void) | undefined
		let detachTouch: (() => void) | undefined

		void (async () => {
			const [core, charts, components, renderers] = await Promise.all([
				import("echarts/core"),
				import("echarts/charts"),
				import("echarts/components"),
				import("echarts/renderers"),
			])
			if (abortController.signal.aborted) {
				return
			}
			core.use([
				charts.LineChart,
				charts.BarChart,
				components.GridComponent,
				components.TooltipComponent,
				components.LegendComponent,
				renderers.CanvasRenderer,
			])
			chartRef.current = core.init(container)
			bindLegendStrikethrough(chartRef.current)
			chartRef.current
				.getZr()
				.on("mousemove", (event: { offsetX: number; offsetY: number }) => {
					pointerRef.current = { x: event.offsetX, y: event.offsetY }
				})
			chartRef.current.getZr().on("globalout", () => {
				pointerRef.current = undefined
			})
			unregisterTooltip = registerTooltipChart(chartRef.current)
			if (isCoarsePointer()) {
				detachTouch = attachTouchTooltip(
					container,
					chartRef.current,
					(point) => {
						pointerRef.current = point
					}
				)
			}
			resizeObserver = new ResizeObserver(() => {
				chartRef.current?.resize()
				setHeight(container.clientHeight)
			})
			resizeObserver.observe(container)
			setReady(true)
		})()

		const themeObserver = new MutationObserver(() =>
			setThemeVersion((version) => version + 1)
		)
		themeObserver.observe(document.documentElement, {
			attributes: true,
			attributeFilter: ["class", "style"],
		})

		return () => {
			abortController.abort()
			resizeObserver?.disconnect()
			unregisterTooltip?.()
			detachTouch?.()
			themeObserver.disconnect()
			chartRef.current?.dispose()
			chartRef.current = null
			setReady(false)
		}
	}, [])

	useEffect(() => {
		const container = containerRef.current
		const chart = chartRef.current
		if (!ready || !container || !chart || !crosshairGroup) {
			return
		}
		const enter = () => {
			hoveredRef.current = true
		}
		const leave = () => {
			hoveredRef.current = false
		}
		container.addEventListener("pointerenter", enter)
		container.addEventListener("pointerleave", leave)
		chart.group = crosshairGroup
		crosshairMembers.set(
			crosshairGroup,
			(crosshairMembers.get(crosshairGroup) ?? 0) + 1
		)
		void import("echarts/core").then((core) => core.connect(crosshairGroup))
		return () => {
			const remaining = (crosshairMembers.get(crosshairGroup) ?? 1) - 1
			if (remaining > 0) {
				crosshairMembers.set(crosshairGroup, remaining)
			} else {
				crosshairMembers.delete(crosshairGroup)
				void import("echarts/core").then((core) =>
					core.disconnect(crosshairGroup)
				)
			}
			container.removeEventListener("pointerenter", enter)
			container.removeEventListener("pointerleave", leave)
			chart.group = ""
			hoveredRef.current = false
		}
	}, [ready, crosshairGroup])

	useEffect(() => {
		if (!ready || !chartRef.current) {
			return
		}
		chartRef.current.setOption(
			buildOption(
				props,
				legendPlacement,
				showXLabels,
				() => !crosshairGroup || hoveredRef.current,
				chartRef.current,
				() => pointerRef.current
			),
			{ notMerge: true }
		)
	}, [
		ready,
		themeVersion,
		props.timestamps,
		props.series,
		props.type,
		props.yAxis?.min,
		props.yAxis?.max,
		props.format?.id,
		props.format?.decimals,
		props.locale,
		crosshairGroup,
		legendPlacement,
		showXLabels,
	])

	return (
		<div
			className={cn("relative h-80 min-h-0 w-full overflow-hidden", className)}
		>
			<div ref={containerRef} className="absolute inset-0 touch-pan-y" />
		</div>
	)
}
