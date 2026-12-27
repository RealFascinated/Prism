import type { ECharts, EChartsCoreOption } from "echarts/core"
import { useEffect, useLayoutEffect, useRef, useState } from "react"
import { cn } from "cn"
import {
	bindLegendStrikethrough,
	buildLegendOption,
	chartGridInset,
	legendHeight,
	legendRightWidth,
	chartFontFamily,
	readToken,
	rgba,
	seriesPalette,
	readChartColors,
	transparentTooltipShell,
} from "@/lib/charts/chart-theme"
import type { LegendPosition } from "@/lib/dashboard/dashboards"
import type { ValueFormat } from "@/lib/panels/display"
import { formatAxisTime, formatTooltipTime } from "@/lib/format/format"
import {
	formatAxisValue,
	formatValue,
	usesBinaryByteUnits,
} from "@/lib/format/formats"
import { barWidthPixels } from "@/lib/charts/bar-width"
import {
	isWithinSnapReach,
	lineDataWithPartialEnd,
	linePointSymbol,
	pickHoveredSeries,
	populatedPoints,
	stackSpans,
} from "@/lib/charts/time-series-points"
import { chartRange } from "@/lib/charts/time-series-range"
import { axisNeedsYear, timeAxisStep } from "@/lib/charts/time-axis"
import {
	claimTooltip,
	isTooltipSuppressed,
	registerTooltipChart,
} from "@/lib/charts/chart-tooltip-registry"
import { type ChartSession, useLazyChart } from "@/lib/charts/use-lazy-chart"
import { pointerTooltipOptions } from "@/lib/charts/tooltip-layout"
import {
	sortTooltipRows,
	type TooltipRow,
	tooltipHtml,
} from "@/lib/charts/tooltip-rows"

/** One line or bar series; `values` lines up with the chart's `timestamps`. */
type TimeSeries = {
	name: string
	previousOf?: string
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
	label?: string
	showSingleSeriesLegend?: boolean
	/** Fixed ends of the value axis; an end left out fits the data, and bars keep 0 in view. */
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

/** Room for half a date label right of the plot: ECharts clips the last label when its tick sits just before the edge. */
const timeLabelInset = 20

const partialOpacity = 0.45

function rangeOfValues(
	series: TimeSeries[],
	stacked: boolean,
	buckets: number
) {
	let min = Infinity
	let max = -Infinity
	for (let bucket = 0; bucket < buckets; bucket++) {
		const values = series.map((entry) => entry.values[bucket] ?? null)
		const spans = stacked
			? stackSpans(
					values.map((value, index) =>
						series[index].previousOf === undefined ? value : null
					)
				)
			: undefined
		values.forEach((value, index) => {
			if (value !== null) {
				const [low, high] = spans?.[index] ?? [value, value]
				min = Math.min(min, low, high)
				max = Math.max(max, low, high)
			}
		})
	}
	return {
		min: Number.isFinite(min) ? min : 0,
		max: Number.isFinite(max) ? max : 0,
	}
}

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
	width: number,
	getPointer: () => Pointer | undefined,
	hiddenSeries: ReadonlySet<string>
): EChartsCoreOption {
	const { foreground, muted, border, card } = readChartColors()
	const currentSeries = series.filter((entry) => entry.previousOf === undefined)
	const palette = seriesPalette(currentSeries.length)
	const colorByName = new Map(
		currentSeries.map((entry, index) => [entry.name, palette[index]])
	)
	// An overlay whose current series is missing takes the text colour, which stays readable across the bars it crosses.
	const overlayColor = readToken("--foreground")
	const colors = series.map(
		(entry) => colorByName.get(entry.previousOf ?? entry.name) ?? overlayColor
	)
	const paletteCss = colors.map((color, index) =>
		rgba(
			color,
			series[index].previousOf === undefined
				? 1
				: colorByName.has(series[index].previousOf)
					? 0.55
					: 0.8
		)
	)
	const gridColor = rgba(border, 0.6)
	const filled = type === "line" && currentSeries.length === 1
	const stacked = type === "bar" && currentSeries.length > 1
	const formatId = format?.id ?? "short"
	const startsAtZero =
		type === "bar" ||
		filled ||
		(format?.decimals === 0 && formatId === "number") ||
		formatId === "percent" ||
		formatId === "percent_unit"
	const binaryAxis = usesBinaryByteUnits(formatId)
	const values = binaryAxis
		? rangeOfValues(series, stacked, timestamps.length)
		: { min: 0, max: 0 }
	const minimum =
		yAxis?.min ?? (startsAtZero ? Math.min(0, values.min) : values.min)
	const maximum =
		yAxis?.max ?? (startsAtZero ? Math.max(0, values.max) : values.max)
	const binaryInterval =
		binaryAxis && maximum > minimum
			? 2 ** Math.max(0, Math.round(Math.log2((maximum - minimum) / 5)))
			: undefined
	const tooltipColors = { foreground, muted, border: rgba(border), card }
	const formatTooltip = (value: number) =>
		formatValue(value, format?.id ?? "number", format?.decimals, locale)
	const range = chartRange(timestamps, bucketSeconds, from, to)
	const bucketByMillis = new Map(
		range.positions.map((position, bucket) => [position * 1000, bucket])
	)

	const spanSeconds = range.max - range.min
	const plotWidth =
		width -
		chartGridInset -
		timeLabelInset -
		(legendPlacement === "right" ? legendRightWidth : 0)
	const barWidth = barWidthPixels(plotWidth, spanSeconds, bucketSeconds)
	const startsOnBucket = timestamps.length > 1 && range.min === timestamps[0]
	const tickStep = timeAxisStep(
		plotWidth,
		spanSeconds,
		startsOnBucket ? bucketSeconds : 0
	)
	const withYear = axisNeedsYear(spanSeconds)

	const rowsByBucket = new Map<number, TooltipRow[]>()
	const cachedTooltips = new Map<string, string>()
	const rowsFor = (bucket: number) => {
		let rows = rowsByBucket.get(bucket)
		if (!rows) {
			rows = []
			for (let index = 0; index < series.length; index++) {
				const entry = series[index]
				const value = entry.values[bucket]
				if (
					value != null &&
					!hiddenSeries.has(entry.previousOf ?? entry.name)
				) {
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
		textStyle: { color: muted, fontFamily: chartFontFamily, fontSize: 12 },
		animation: false,
		grid: {
			left: chartGridInset,
			right:
				(legendPlacement === "right" ? legendRightWidth : 0) +
				(showXLabels ? timeLabelInset : chartGridInset),
			top: legendPlacement === "top" ? legendHeight : chartGridInset,
			bottom: legendPlacement === "bottom" ? legendHeight + 6 : 6,
			outerBoundsMode: "same",
			outerBoundsContain: "axisLabel",
		},
		tooltip: {
			trigger: "axis",
			...pointerTooltipOptions(chart),
			...transparentTooltipShell(),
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
						? stackSpans(
								series.map((entry) =>
									entry.previousOf === undefined
										? (entry.values[bucket] ?? null)
										: null
								)
							)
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
		legend: {
			...buildLegendOption(legendPlacement !== undefined, legendPlacement),
			data: currentSeries.map((entry) => entry.name),
			selected: Object.fromEntries(
				series.map((entry) => [
					entry.name,
					!hiddenSeries.has(entry.previousOf ?? entry.name),
				])
			),
		},
		xAxis: {
			type: "value",
			min: range.min * 1000,
			max: range.max * 1000,
			// Equal bounds fix the step while ticks stay on its multiples; `interval` would count from `min`.
			minInterval: tickStep * 1000,
			maxInterval: tickStep * 1000,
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
				// ECharts also puts a tick on each end of the axis, even between two steps.
				showMinLabel: range.min % tickStep === 0,
				showMaxLabel: range.max % tickStep === 0,
				margin: 10,
				formatter: (value: number) =>
					formatAxisTime(value, locale, tickStep, withYear),
			},
			splitLine: {
				show: true,
				showMinLine: range.min % tickStep === 0,
				showMaxLine: range.max % tickStep === 0,
				lineStyle: { color: rgba(border, 0.35) },
			},
		},
		yAxis: {
			type: "value",
			scale: !startsAtZero,
			min:
				yAxis?.min ??
				(binaryInterval === undefined
					? undefined
					: Math.floor(minimum / binaryInterval) * binaryInterval),
			max:
				yAxis?.max ??
				(binaryInterval === undefined
					? undefined
					: Math.ceil(maximum / binaryInterval) * binaryInterval),
			interval: binaryInterval,
			minInterval: format?.decimals === 0 && !binaryAxis ? 1 : undefined,
			axisLine: { show: false },
			axisTick: { show: false },
			axisLabel: {
				color: muted,
				margin: 8,
				formatter: (value: number) =>
					formatAxisValue(value, formatId, format?.decimals, locale),
			},
			splitLine: { lineStyle: { color: gridColor } },
		},
		series: series.map((entry, index) => {
			const color = colors[index]
			const previous = entry.previousOf !== undefined
			const seriesType = previous ? "line" : type
			const points =
				seriesType === "line"
					? populatedPoints(range.positions, entry.values)
					: []
			const lastPoint = points.at(-1)
			const hasPartialEnd =
				!previous &&
				partialBucket !== undefined &&
				range.positions[partialBucket] * 1000 === lastPoint?.value[0]
			const segmentStart = hasPartialEnd ? points.at(-2)?.value : undefined
			const linePoints = lineDataWithPartialEnd(points, hasPartialEnd)
			return {
				name: entry.name,
				type: seriesType,
				stack: stacked && !previous ? "total" : undefined,
				smooth: seriesType === "line" && smooth,
				showSymbol: seriesType === "line",
				symbol:
					seriesType === "line"
						? (_value: unknown, params: { dataIndex: number }) =>
								linePointSymbol(
									linePoints[params.dataIndex - 1]?.[1] == null &&
										linePoints[params.dataIndex + 1]?.[1] == null
								)
						: undefined,
				symbolSize: 6,
				lineStyle: {
					width: 2,
					color: paletteCss[index],
					type: previous ? "dashed" : "solid",
				},
				itemStyle: {
					color: paletteCss[index],
					...(seriesType === "bar" && !stacked
						? { borderRadius: [2, 2, 0, 0] }
						: {}),
				},
				areaStyle:
					!filled || previous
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
				barWidth: seriesType === "bar" ? barWidth : undefined,
				markLine: {
					silent: true,
					symbol: "none",
					label: { show: false },
					data: [
						...(index === 0 && referenceLine !== undefined
							? [
									{
										yAxis: referenceLine,
										lineStyle: {
											type: "dashed",
											color: muted,
											opacity: 0.55,
											width: 1,
										},
									},
								]
							: []),
						...(segmentStart && lastPoint
							? [
									[
										{
											coord: segmentStart,
											lineStyle: {
												type: "dashed",
												color: rgba(color),
												width: 2,
											},
										},
										{ coord: lastPoint.value },
									],
								]
							: []),
					],
				},
				emphasis: { focus: "none" },
				blur: {
					itemStyle: { opacity: 1 },
					lineStyle: { opacity: 1 },
					areaStyle: { opacity: 1 },
				},
				data:
					seriesType === "bar"
						? range.positions.map((position, bucket) => {
								const value: [number, number | null] = [
									position * 1000,
									entry.values[bucket] ?? null,
								]
								return bucket === partialBucket
									? { value, itemStyle: { opacity: partialOpacity } }
									: value
							})
						: linePoints,
			}
		}),
	}
}

function legendPlacementFor(props: TimeSeriesChartProps, height: number) {
	if (props.series.some((entry) => entry.previousOf !== undefined)) {
		return undefined
	}
	return (props.showSingleSeriesLegend ||
		props.series.filter((entry) => entry.previousOf === undefined).length >
			1) &&
		props.legend !== "hidden" &&
		(props.legend === "right" || height >= legendMinHeight)
		? props.legend
		: undefined
}

/**
 * ECharts is loaded in the browser only, and an instance is created once the
 * panel is near the viewport, so server rendering outputs just the empty
 * container.
 */
export function TimeSeriesChart(props: TimeSeriesChartProps) {
	const { className } = props
	const hasComparison = props.series.some(
		(entry) => entry.previousOf !== undefined
	)
	const name =
		props.label ??
		(props.type === "bar" ? "Bar chart over time" : "Line chart over time")
	const seriesNames = props.series
		.filter((entry) => entry.previousOf === undefined)
		.map((entry) => entry.name)
	const summary = `${seriesNames.slice(0, 5).join(", ")}${seriesNames.length > 5 ? ` and ${seriesNames.length - 5} more` : ""}. ${props.timestamps.length} time buckets.${hasComparison ? " Dashed lines show the previous period." : ""}${props.partialBucket === undefined ? "" : " The last bucket is in progress."}`
	const [hiddenSeries, setHiddenSeries] = useState<ReadonlySet<string>>(
		() => new Set()
	)
	const [legendColors, setLegendColors] = useState<string[]>([])
	// The legend is drawn from props, so its colours are set before the browser paints rather than when the lazy chart mounts.
	useLayoutEffect(() => {
		setLegendColors(
			seriesPalette(seriesNames.length).map((color) => rgba(color))
		)
	}, [seriesNames.length])
	const comparisonLegend =
		hasComparison &&
		props.legend !== "hidden" &&
		(props.showSingleSeriesLegend || seriesNames.length > 1)
	const containerRef = useRef<HTMLDivElement>(null)
	const propsRef = useRef({ props, hiddenSeries })
	useEffect(() => {
		propsRef.current = { props, hiddenSeries }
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
			let width = container.clientWidth
			let height = container.clientHeight
			const update = () => {
				const { props: latest, hiddenSeries: hidden } = propsRef.current
				const isComparison = latest.series.some(
					(entry) => entry.previousOf !== undefined
				)
				const legendPlacement = legendPlacementFor(latest, height)
				const showXLabels = height >= axisLabelsMinHeight
				instance.setOption(
					buildOption(
						latest,
						legendPlacement,
						showXLabels,
						instance,
						width,
						() => (pointer.active ? pointer : undefined),
						isComparison ? hidden : new Set()
					),
					{ notMerge: true, lazyUpdate: true }
				)
			}
			return {
				chart: instance,
				update,
				resize: (nextWidth, nextHeight) => {
					width = nextWidth
					height = nextHeight
					// The update is lazy, so the resize draws the new option and size in one pass.
					update()
					instance.resize({ width, height })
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
			props.legend,
			props.showSingleSeriesLegend,
			props.smooth,
			props.from,
			props.to,
			props.bucketSeconds,
			props.yAxis?.min,
			props.yAxis?.max,
			props.format?.id,
			props.format?.decimals,
			props.locale,
			props.areaFill,
			props.referenceLine,
			hiddenSeries,
		]
	)

	const legend = comparisonLegend && (
		<div
			role="group"
			aria-label="Chart series"
			className={cn(
				"flex shrink-0 flex-wrap justify-center gap-x-3 gap-y-1 px-1 py-1",
				props.legend === "right" &&
					"max-w-36 flex-col justify-start overflow-auto"
			)}
		>
			{seriesNames.map((seriesName, index) => (
				<button
					key={seriesName}
					type="button"
					aria-pressed={!hiddenSeries.has(seriesName)}
					className="flex min-w-0 items-center gap-1 rounded-sm text-xs focus-visible:outline-2 focus-visible:outline-ring"
					onClick={() =>
						setHiddenSeries((current) => {
							const next = new Set(current)
							if (next.has(seriesName)) {
								next.delete(seriesName)
							} else {
								next.add(seriesName)
							}
							return next
						})
					}
				>
					<span
						aria-hidden="true"
						className="size-2.5 shrink-0 rounded-sm"
						style={{
							backgroundColor: hiddenSeries.has(seriesName)
								? "var(--muted-foreground)"
								: legendColors[index],
						}}
					/>
					<span
						className={cn(
							"truncate",
							hiddenSeries.has(seriesName) && "line-through"
						)}
					>
						{seriesName}
					</span>
				</button>
			))}
		</div>
	)

	return (
		<div
			className={cn(
				"relative flex h-80 min-h-0 w-full flex-col overflow-hidden",
				className
			)}
		>
			{props.legend === "top" && legend}
			<div className="relative flex min-h-0 flex-1">
				<div className="relative min-w-0 flex-1">
					<div
						ref={containerRef}
						role="img"
						aria-label={name}
						aria-description={summary}
						className="absolute inset-0 touch-pan-y"
					/>
				</div>
				{props.legend === "right" && legend}
			</div>
			{props.legend === "bottom" && legend}
			{hasComparison && (
				<div className="flex min-h-5 shrink-0 items-center justify-center gap-2 text-xs text-muted-foreground">
					<span
						aria-hidden="true"
						className="w-4 border-t-2 border-dashed border-current"
					/>
					Previous period
				</div>
			)}
		</div>
	)
}
