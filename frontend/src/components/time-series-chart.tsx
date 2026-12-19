import type { ECharts, EChartsCoreOption } from "echarts/core"
import { useEffect, useRef } from "react"
import { cn } from "cn"
import {
	bindLegendStrikethrough,
	buildLegendOption,
	chartGridInset,
	legendHeight,
	legendRightWidth,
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
	isWithinSnapReach,
	pickHoveredSeries,
	populatedPoints,
	stackSpans,
} from "@/lib/time-series-points"
import { chartRange } from "@/lib/time-series-range"
import {
	claimTooltip,
	isTooltipSuppressed,
	registerTooltipChart,
} from "@/lib/chart-tooltip-registry"
import { type ChartSession, useLazyChart } from "@/lib/use-lazy-chart"
import { pointerTooltipOptions } from "@/lib/tooltip-layout"
import {
	sortTooltipRows,
	type TooltipRow,
	tooltipHtml,
} from "@/lib/tooltip-rows"

/** One line or bar series; `values` lines up with the chart's `timestamps`. */
type TimeSeries = {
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
	/** Index of the bucket that is still filling; it is drawn faded (bars) or dashed (lines) and its tooltip says so. */
	partialBucket?: number
	type?: "line" | "bar"
	className?: string
	/** Fixed ends of the value axis; an end left out fits the data (bars always reach 0). */
	yAxis?: { min?: number; max?: number }
	/** Where the legend sits; it is dropped for a single series and when the panel is too short. */
	legend: LegendPosition
	/** Draws line series as smooth curves; bars ignore it. */
	smooth?: boolean
	/** Format of axis labels and tooltip values; without one the axis is abbreviated (1.2K) and tooltips show plain numbers. */
	format?: ValueFormat
	locale: string
	/** How a single line series fills the area below it; dashboards keep the gradient. */
	areaFill?: "gradient" | "flat"
	/** A horizontal value to mark with a quiet dashed line, such as a tick budget. */
	referenceLine?: number
}

type Pointer = { x: number; y: number }

/** Tooltips cached per bucket and highlighted series; cleared past this many entries. */
const maxCachedTooltips = 256

type TooltipParam = {
	value?: [number, number | null]
}

/** Below these container heights the legend, then the x-axis labels, are dropped so the plot never overflows. */
const legendMinHeight = 160
const axisLabelsMinHeight = 96

const partialOpacity = 0.45

function buildOption(
	{
		timestamps,
		bucketSeconds,
		from,
		to,
		series,
		partialBucket,
		type = "line",
		yAxis,
		smooth = false,
		format,
		locale,
		areaFill = "gradient",
		referenceLine,
	}: TimeSeriesChartProps,
	legendPlacement: "top" | "bottom" | "right" | undefined,
	showXLabels: boolean,
	chart: ECharts,
	getPointer: () => Pointer | undefined
): EChartsCoreOption {
	const foreground = rgba(readToken("--foreground"))
	const muted = rgba(readToken("--muted-foreground"))
	const border = readToken("--border")
	const card = rgba(readToken("--card"))
	const palette = seriesPalette(series.length)
	const paletteCss = palette.map((color) => rgba(color))
	const gridColor = rgba(border, 0.6)
	const filled = type === "line" && series.length === 1
	const stacked = type === "bar" && series.length > 1
	const tooltipColors = { foreground, muted, border: rgba(border), card }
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

	const rowsByBucket = new Map<number, TooltipRow[]>()
	const cachedTooltips = new Map<string, string>()
	const rowsFor = (bucket: number) => {
		let rows = rowsByBucket.get(bucket)
		if (!rows) {
			rows = []
			for (let index = 0; index < series.length; index++) {
				const value = series[index].values[bucket]
				if (value != null) {
					rows.push({
						name: series[index].name,
						color: paletteCss[index],
						value,
						seriesIndex: index,
					})
				}
			}
			rows = sortTooltipRows(rows)
			rowsByBucket.set(bucket, rows)
		}
		return rows
	}

	return {
		color: paletteCss,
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
			...pointerTooltipOptions(chart),
			padding: 0,
			backgroundColor: "transparent",
			borderWidth: 0,
			extraCssText: "box-shadow: none;",
			axisPointer: {
				type: type === "bar" ? "shadow" : "line",
				lineStyle: { color: rgba(border, 0.9), width: 1 },
				shadowStyle: { color: rgba(border, 0.15) },
			},
			formatter: (params: TooltipParam | TooltipParam[]) => {
				if (isTooltipSuppressed()) {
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
				const rows = rowsFor(bucket)
				if (rows.length === 0) {
					return ""
				}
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
				const cacheKey = `${bucket}:${hoveredIndex ?? ""}`
				const cached = cachedTooltips.get(cacheKey)
				if (cached !== undefined) {
					return cached
				}
				const html = tooltipHtml(
					formatTooltipTime(timestamps[bucket] * 1000, locale, bucketSeconds) +
						(bucket === partialBucket ? " · in progress" : ""),
					rows,
					hoveredIndex,
					formatTooltip,
					tooltipColors
				)
				if (cachedTooltips.size >= maxCachedTooltips) {
					cachedTooltips.clear()
				}
				cachedTooltips.set(cacheKey, html)
				return html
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
			// Whole-number formats never label fractional ticks, so a flat zero line has no 0,0,1,1 axis.
			minInterval: format?.decimals === 0 ? 1 : undefined,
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
				smooth: type === "line" && smooth,
				showSymbol: type === "line",
				symbol: "circle",
				symbolSize: 6,
				lineStyle: { width: 2, color: rgba(color) },
				itemStyle: {
					color: rgba(color),
					...(type === "bar" && !stacked ? { borderRadius: [2, 2, 0, 0] } : {}),
				},
				areaStyle: !filled
					? undefined
					: areaFill === "flat"
						? { color: rgba(color, 0.12) }
						: {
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
							},
				barWidth: type === "bar" ? barWidth : undefined,
				markLine:
					index === 0 && referenceLine !== undefined
						? {
								silent: true,
								symbol: "none",
								label: { show: false },
								lineStyle: {
									type: "dashed",
									color: muted,
									opacity: 0.55,
									width: 1,
								},
								data: [{ yAxis: referenceLine }],
							}
						: undefined,
				emphasis: { focus: "none" },
				blur: {
					itemStyle: { opacity: 1 },
					lineStyle: { opacity: 1 },
					areaStyle: { opacity: 1 },
				},
				data:
					type === "bar"
						? range.positions.map((position, bucket) => {
								const value: [number, number | null] = [
									position * 1000,
									entry.values[bucket] ?? null,
								]
								return bucket === partialBucket
									? { value, itemStyle: { opacity: partialOpacity } }
									: value
							})
						: populatedPoints(range.positions, entry.values).map((point) => {
								const isPartial =
									bucketByMillis.get(point.value[0]) === partialBucket
								if (point.isolated && !isPartial) {
									return point.value
								}
								return {
									value: point.value,
									...(point.isolated
										? {}
										: {
												itemStyle: { opacity: 0 },
												emphasis: { itemStyle: { opacity: 1 } },
											}),
									...(isPartial ? { lineStyle: { type: "dashed" } } : {}),
								}
							}),
			}
		}),
	}
}

function legendPlacementFor(props: TimeSeriesChartProps, height: number) {
	return props.series.length > 1 &&
		props.legend !== "hidden" &&
		(props.legend === "right" || height >= legendMinHeight)
		? props.legend
		: undefined
}

/**
 * ECharts is loaded in the browser only, and an instance is created once the
 * panel is near the viewport, so server rendering outputs just the empty
 * container. The time axis shows the browser's timezone.
 */
export function TimeSeriesChart(props: TimeSeriesChartProps) {
	const { className } = props
	const containerRef = useRef<HTMLDivElement>(null)
	const propsRef = useRef(props)
	useEffect(() => {
		propsRef.current = props
	})

	useLazyChart(
		containerRef,
		(container, echarts): ChartSession => {
			const instance = echarts.init(container)
			bindLegendStrikethrough(instance)
			const pointer = { x: 0, y: 0, active: false }
			instance
				.getZr()
				.on("mousemove", (event: { offsetX: number; offsetY: number }) => {
					pointer.x = event.offsetX
					pointer.y = event.offsetY
					pointer.active = true
				})
			instance.getZr().on("globalout", () => {
				pointer.active = false
			})
			const unregisterTooltip = registerTooltipChart(instance, {
				onPoint: (point) => {
					pointer.x = point.x
					pointer.y = point.y
					pointer.active = true
				},
			})
			let height = container.clientHeight
			let layout = ""
			const update = () => {
				const latest = propsRef.current
				const legendPlacement = legendPlacementFor(latest, height)
				const showXLabels = height >= axisLabelsMinHeight
				layout = `${legendPlacement}:${showXLabels}`
				instance.setOption(
					buildOption(latest, legendPlacement, showXLabels, instance, () =>
						pointer.active ? pointer : undefined
					),
					{ notMerge: true, lazyUpdate: true }
				)
			}
			return {
				chart: instance,
				update,
				resize: (width, nextHeight) => {
					instance.resize({ width, height: nextHeight })
					height = nextHeight
					const legendPlacement = legendPlacementFor(propsRef.current, height)
					if (
						layout !== `${legendPlacement}:${height >= axisLabelsMinHeight}`
					) {
						update()
					}
				},
				dispose: () => {
					unregisterTooltip()
					instance.dispose()
				},
			}
		},
		[
			props.timestamps,
			props.series,
			props.partialBucket,
			props.type,
			props.yAxis?.min,
			props.yAxis?.max,
			props.format?.id,
			props.format?.decimals,
			props.locale,
			props.areaFill,
			props.referenceLine,
		]
	)

	return (
		<div
			className={cn("relative h-80 min-h-0 w-full overflow-hidden", className)}
		>
			<div ref={containerRef} className="absolute inset-0 touch-pan-y" />
		</div>
	)
}
