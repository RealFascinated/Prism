import type { ECharts, EChartsCoreOption } from "echarts/core"
import { useEffect, useRef } from "react"
import { cn } from "cn"
import { chartFontFamily, readToken, rgba } from "@/lib/chart-theme"
import {
	claimTooltip,
	isTooltipSuppressed,
	registerTooltipChart,
} from "@/lib/chart-tooltip-registry"
import type { ColorScale } from "@/lib/dashboards"
import type { ValueFormat } from "@/lib/display"
import { formatClockTime, formatDate, formatTooltipTime } from "@/lib/format"
import { formatValue } from "@/lib/formats"
import {
	colorScaleRgb,
	columnRange,
	type HeatmapData,
} from "@/lib/heatmap-data"
import { pointerTooltipOptions } from "@/lib/tooltip-layout"
import { tooltipHtml } from "@/lib/tooltip-rows"
import { type ChartSession, useLazyChart } from "@/lib/use-lazy-chart"

type HeatmapChartProps = {
	data: HeatmapData
	colorScale: ColorScale
	format?: ValueFormat
	locale: string
	className?: string
	label?: string
}

type HeatmapParam = { data?: [number, number, number] }

const dayInSeconds = 86_400

function bucketLength(timestamps: number[]) {
	return timestamps.length > 1 ? timestamps[1] - timestamps[0] : 60
}

function buildOption(
	{ data, colorScale, format, locale }: HeatmapChartProps,
	chart: ECharts
): EChartsCoreOption {
	const foreground = rgba(readToken("--foreground"))
	const muted = rgba(readToken("--muted-foreground"))
	const border = readToken("--border")
	const card = rgba(readToken("--card"))
	const color = colorScaleRgb[colorScale]
	const seconds = bucketLength(data.timestamps)
	const formatBound = (value: number) =>
		formatValue(value, format?.id ?? "short", format?.decimals, locale)
	const columnCount = data.bounds.length - 1

	return {
		backgroundColor: "transparent",
		textStyle: { color: muted, fontFamily: chartFontFamily, fontSize: 12 },
		animation: false,
		useUTC: true,
		grid: {
			left: 8,
			right: 8,
			top: 8,
			bottom: 4,
			containLabel: true,
			outerBoundsContain: "axisLabel",
		},
		tooltip: {
			trigger: "item",
			...pointerTooltipOptions(chart),
			padding: 0,
			backgroundColor: "transparent",
			borderWidth: 0,
			extraCssText: "box-shadow: none;",
			formatter: (param: HeatmapParam) => {
				if (isTooltipSuppressed() || !param.data) {
					return ""
				}
				claimTooltip(chart)
				const [timeIndex, column, observations] = param.data
				const [lower, upper] = columnRange(data.bounds, column)
				return tooltipHtml(
					formatTooltipTime(data.timestamps[timeIndex] * 1000, locale, seconds),
					[
						{
							name: `${formatBound(lower)} – ${formatBound(upper)}`,
							color: rgba(color),
							value: observations,
							seriesIndex: 0,
						},
					],
					0,
					(value) => formatValue(value, "number", 0, locale),
					{ foreground, muted, border: rgba(border), card }
				)
			},
		},
		visualMap: {
			type: "continuous",
			show: false,
			dimension: 2,
			min: 0,
			max: Math.max(data.maxObservations, 1),
			inRange: { color: [rgba(color, 0.12), rgba(color)] },
		},
		xAxis: {
			type: "category",
			data: data.timestamps.map((timestamp) =>
				seconds >= dayInSeconds
					? formatDate(new Date(timestamp * 1000).toISOString(), locale)
					: formatClockTime(timestamp * 1000, locale)
			),
			splitArea: { show: false },
			axisLine: { show: false },
			axisTick: { show: false },
			axisLabel: { color: muted, hideOverlap: true, margin: 10 },
		},
		yAxis: {
			type: "category",
			data: Array.from({ length: columnCount }, (_, column) =>
				formatBound(data.bounds[column])
			),
			splitArea: { show: false },
			axisLine: { show: false },
			axisTick: { show: false },
			axisLabel: { color: muted, hideOverlap: true, margin: 8 },
		},
		series: [
			{
				type: "heatmap",
				data: data.cells,
				itemStyle: { borderColor: card, borderWidth: 1 },
				emphasis: { itemStyle: { borderColor: foreground, borderWidth: 1 } },
			},
		],
	}
}

/** ECharts is loaded in the browser only; server rendering outputs just the empty container. */
export function HeatmapChart(props: HeatmapChartProps) {
	const { className } = props
	const containerRef = useRef<HTMLDivElement>(null)
	const propsRef = useRef(props)
	useEffect(() => {
		propsRef.current = props
	})

	useLazyChart(
		containerRef,
		(container, echarts): ChartSession => {
			const chart = echarts.init(container)
			const unregisterTooltip = registerTooltipChart(chart, {
				locateItem: ({ x, y }) => {
					const target = chart.getZr().findHover(x, y)?.target
					const found = target ? echarts.helper.getECData(target) : undefined
					return found?.seriesIndex == null || found.dataIndex == null
						? undefined
						: { seriesIndex: found.seriesIndex, dataIndex: found.dataIndex }
				},
			})
			const update = () => {
				chart.setOption(buildOption(propsRef.current, chart), {
					notMerge: true,
					lazyUpdate: true,
				})
			}
			return {
				chart,
				update,
				resize: (width, height) => {
					chart.resize({ width, height })
					update()
				},
				dispose: () => {
					unregisterTooltip()
					chart.dispose()
				},
			}
		},
		[
			props.data,
			props.colorScale,
			props.format?.id,
			props.format?.decimals,
			props.locale,
		]
	)

	return (
		<div
			className={cn("relative h-80 min-h-0 w-full overflow-hidden", className)}
		>
			<div
				ref={containerRef}
				className="absolute inset-0"
				role="img"
				aria-label={props.label ?? "Distribution over time"}
				aria-description={`${props.data.timestamps.length} time buckets and ${props.data.bounds.length - 1} value ranges. More saturated cells show more observations.`}
			/>
		</div>
	)
}
