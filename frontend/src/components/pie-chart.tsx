import type { ECharts, EChartsCoreOption } from "echarts/core"
import { useEffect, useRef } from "react"
import { cn } from "cn"
import {
	bindLegendStrikethrough,
	buildLegendOption,
	chartFontFamily,
	readToken,
	rgba,
	seriesPalette,
} from "@/lib/chart-theme"
import type { LegendPosition, PieValueLabel } from "@/lib/dashboards"
import type { ValueFormat } from "@/lib/display"
import {
	claimTooltip,
	isTooltipSuppressed,
	registerTooltipChart,
} from "@/lib/chart-tooltip-registry"
import { formatValue } from "@/lib/formats"
import { type ChartSession, useLazyChart } from "@/lib/use-lazy-chart"
import { type PieSlice, pieTooltipRows } from "@/lib/pie-data"
import { pointerTooltipOptions } from "@/lib/tooltip-layout"
import { tooltipHtml } from "@/lib/tooltip-rows"
import { type PieLayout, pieLayout, pieSliceLabel } from "@/lib/pie-layout"

type PieChartProps = {
	slices: PieSlice[]
	donut: boolean
	legend: LegendPosition
	showValues: PieValueLabel | undefined
	format?: ValueFormat
	locale: string
	className?: string
	label?: string
}

type PieParam = {
	name?: string
	value?: number
	percent?: number
	dataIndex?: number
}

function buildOption(
	{ slices, showValues, format, locale }: PieChartProps,
	layout: PieLayout,
	chart: ECharts
): EChartsCoreOption {
	const foreground = rgba(readToken("--foreground"))
	const muted = rgba(readToken("--muted-foreground"))
	const border = readToken("--border")
	const card = rgba(readToken("--card"))
	const palette = seriesPalette(slices.length).map((color) => rgba(color))
	const formatAmount = (value: number) =>
		formatValue(value, format?.id ?? "number", format?.decimals, locale)
	const tooltipRows = pieTooltipRows(slices, palette)
	const formatPercent = (percent: number) =>
		formatValue(percent, "percent", 1, locale)
	const { placement } = layout
	const showLegend = placement !== "none"
	const showLabels = layout.labelLines > 0
	const legendOnRight = placement === "right"
	const legendOption = buildLegendOption(
		showLegend,
		placement === "none" ? "top" : placement
	)

	return {
		color: palette,
		backgroundColor: "transparent",
		textStyle: { color: muted, fontFamily: chartFontFamily, fontSize: 12 },
		animation: false,
		tooltip: {
			trigger: "item",
			...pointerTooltipOptions(chart),
			padding: 0,
			backgroundColor: "transparent",
			borderWidth: 0,
			extraCssText: "box-shadow: none;",
			formatter: (param: PieParam) => {
				if (isTooltipSuppressed()) {
					return ""
				}
				claimTooltip(chart)
				return tooltipHtml(
					undefined,
					tooltipRows,
					param.dataIndex,
					formatAmount,
					{ foreground, muted, border: rgba(border), card }
				)
			},
		},
		legend: legendOnRight
			? { ...legendOption, bottom: "auto", top: "middle" }
			: {
					...legendOption,
					width: Math.max(0, (layout.legendBox?.width ?? 0) - 16),
				},
		series: [
			{
				type: "pie",
				radius: [layout.innerRadius, layout.outerRadius],
				center: layout.center,
				minAngle: 3,
				itemStyle: { borderColor: card, borderWidth: 2, borderRadius: 4 },
				label: {
					show: showLabels,
					position: "outside",
					width: layout.labelWidth,
					overflow: "truncate",
					color: muted,
					formatter: (param: PieParam) =>
						pieSliceLabel(showValues, showLegend, {
							name: param.name ?? "",
							amount: formatAmount(param.value ?? 0),
							percent: formatPercent(param.percent ?? 0),
						}) ?? "",
				},
				labelLine: {
					show: showLabels,
					length: 8,
					length2: 8,
					lineStyle: { color: rgba(border) },
				},
				emphasis: { focus: "none", scaleSize: 4 },
				blur: { itemStyle: { opacity: 1 }, label: { opacity: 1 } },
				data: slices.map((slice) => ({ name: slice.name, value: slice.value })),
			},
		],
	}
}

/**
 * ECharts is loaded in the browser only, and an instance is created once the
 * panel is near the viewport, so server rendering outputs just the empty
 * container.
 */
export function PieChart(props: PieChartProps) {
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
			bindLegendStrikethrough(chart)
			const unregisterTooltip = registerTooltipChart(chart, {
				locateItem: ({ x, y }) => {
					const target = chart.getZr().findHover(x, y)?.target
					const data = target ? echarts.helper.getECData(target) : undefined
					return data?.seriesIndex == null || data.dataIndex == null
						? undefined
						: { seriesIndex: data.seriesIndex, dataIndex: data.dataIndex }
				},
			})
			let width = container.clientWidth
			let height = container.clientHeight
			const update = () => {
				const latest = propsRef.current
				const legend = latest.slices.length === 1 ? "hidden" : latest.legend
				const layout = pieLayout({
					legend,
					width,
					height,
					donut: latest.donut,
					labelLines: legend === "hidden" ? 2 : latest.showValues ? 1 : 0,
				})
				chart.setOption(buildOption(latest, layout, chart), {
					notMerge: true,
					lazyUpdate: true,
				})
			}
			return {
				chart,
				update,
				resize: (nextWidth, nextHeight) => {
					chart.resize({ width: nextWidth, height: nextHeight })
					width = nextWidth
					height = nextHeight
					update()
				},
				dispose: () => {
					unregisterTooltip()
					chart.dispose()
				},
			}
		},
		[
			props.slices,
			props.donut,
			props.legend,
			props.showValues,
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
				aria-label={`${props.label ?? (props.donut ? "Donut chart" : "Pie chart")}. ${props.slices.length} categories.`}
				aria-description={props.slices
					.slice(0, 5)
					.map(
						(slice) =>
							`${slice.name}: ${formatValue(slice.value, props.format?.id ?? "number", props.format?.decimals, props.locale)}`
					)
					.join("; ")}
			/>
		</div>
	)
}
