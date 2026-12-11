import type { ECharts, EChartsCoreOption } from "echarts/core"
import { useEffect, useRef } from "react"
import { cn } from "cn"
import {
	bindLegendStrikethrough,
	buildLegendOption,
	escapeHtml,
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
import type { PieSlice } from "@/lib/pie-data"
import { type PieLayout, pieLayout, pieSliceLabel } from "@/lib/pie-layout"

type PieChartProps = {
	slices: PieSlice[]
	donut: boolean
	legend: LegendPosition
	showValues: PieValueLabel | undefined
	format?: ValueFormat
	locale: string
	className?: string
}

type PieParam = {
	name?: string
	value?: number
	percent?: number
	color?: string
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
	const formatPercent = (percent: number) => `${percent.toFixed(1)}%`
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
		textStyle: { color: muted, fontFamily: "inherit", fontSize: 12 },
		animation: false,
		tooltip: {
			trigger: "item",
			confine: true,
			padding: 0,
			backgroundColor: "transparent",
			borderWidth: 0,
			extraCssText: "box-shadow: none;",
			formatter: (param: PieParam) => {
				if (isTooltipSuppressed()) {
					return ""
				}
				claimTooltip(chart)
				return (
					`<div style="min-width:140px;border:1px solid ${rgba(border)};border-radius:var(--radius-md);background:${card};color:${foreground};padding:8px 10px;font-size:12px;line-height:1.4;box-shadow:0 4px 12px rgba(0,0,0,0.12)">` +
					`<div style="display:flex;align-items:center;gap:8px">` +
					`<span style="width:8px;height:8px;flex-shrink:0;border-radius:50%;background:${param.color}"></span>` +
					`<span style="color:${muted};white-space:nowrap">${escapeHtml(param.name ?? "")}</span>` +
					`<span style="margin-left:auto;padding-left:12px;font-weight:500;white-space:nowrap;font-variant-numeric:tabular-nums">${formatAmount(param.value ?? 0)}</span>` +
					`</div>` +
					`<div style="margin-top:2px;text-align:right;color:${muted};font-variant-numeric:tabular-nums">${formatPercent(param.percent ?? 0)}</div>` +
					`</div>`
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
				const layout = pieLayout({
					legend: latest.legend,
					width,
					height,
					donut: latest.donut,
					labelLines:
						latest.legend === "hidden" ? 2 : latest.showValues ? 1 : 0,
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
			<div ref={containerRef} className="absolute inset-0" />
		</div>
	)
}
