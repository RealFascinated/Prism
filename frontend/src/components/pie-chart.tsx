import type { ECharts, EChartsCoreOption } from "echarts/core"
import { useEffect, useRef, useState } from "react"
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

/** ECharts is loaded in the browser only, so server rendering outputs just the empty container. */
export function PieChart(props: PieChartProps) {
	const { className } = props
	const containerRef = useRef<HTMLDivElement>(null)
	const chartRef = useRef<ECharts | null>(null)
	const [ready, setReady] = useState(false)
	const [themeVersion, setThemeVersion] = useState(0)
	const [size, setSize] = useState<{ width: number; height: number } | null>(
		null
	)

	useEffect(() => {
		const container = containerRef.current
		if (!container) {
			return
		}
		const abortController = new AbortController()
		let resizeObserver: ResizeObserver | undefined
		let unregisterTooltip: (() => void) | undefined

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
				charts.PieChart,
				components.TooltipComponent,
				components.LegendComponent,
				renderers.CanvasRenderer,
			])
			const chart = core.init(container)
			chartRef.current = chart
			bindLegendStrikethrough(chart)
			unregisterTooltip = registerTooltipChart(chart, {
				locateItem: ({ x, y }) => {
					const target = chart.getZr().findHover(x, y)?.target
					const data = target ? core.helper.getECData(target) : undefined
					return data?.seriesIndex == null || data.dataIndex == null
						? undefined
						: { seriesIndex: data.seriesIndex, dataIndex: data.dataIndex }
				},
			})
			resizeObserver = new ResizeObserver(() => {
				chartRef.current?.resize()
				setSize({
					width: container.clientWidth,
					height: container.clientHeight,
				})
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
			themeObserver.disconnect()
			chartRef.current?.dispose()
			chartRef.current = null
			setReady(false)
		}
	}, [])

	useEffect(() => {
		if (!ready || !chartRef.current || !size) {
			return
		}
		const layout = pieLayout({
			legend: props.legend,
			width: size.width,
			height: size.height,
			donut: props.donut,
			labelLines: props.legend === "hidden" ? 2 : props.showValues ? 1 : 0,
		})
		chartRef.current.setOption(buildOption(props, layout, chartRef.current), {
			notMerge: true,
		})
	}, [
		ready,
		themeVersion,
		props.slices,
		props.donut,
		props.legend,
		props.showValues,
		props.format?.id,
		props.format?.decimals,
		props.locale,
		size,
	])

	return (
		<div
			className={cn("relative h-80 min-h-0 w-full overflow-hidden", className)}
		>
			<div ref={containerRef} className="absolute inset-0" />
		</div>
	)
}
