import { useEffect, useRef } from "react"
import { cn } from "cn"
import {
	buildLegendOption,
	chartGridInset,
	legendHeight,
	chartFontFamily,
	readToken,
	rgba,
	seriesPalette,
} from "@/lib/chart-theme"
import { formatValue } from "@/lib/formats"
import { linePointSymbol } from "@/lib/time-series-points"
import { tooltipHtml } from "@/lib/tooltip-rows"
import { useLazyChart } from "@/lib/use-lazy-chart"

/** One line of the return curve: the retained share at each offset, null where nothing is settled. */
export type CurveLine = {
	name: string
	values: (number | null)[]
}

type CurveTooltipParam = {
	name: string
	seriesName: string
	seriesIndex: number
	value: unknown
}

type RetentionCurveProps = {
	/** The last offset in days; the x axis runs from day 0 to it. */
	horizon: number
	lines: readonly CurveLine[]
	locale: string
	/** Centred over the empty axes when there is no curve to draw yet. */
	emptyMessage?: string
	className?: string
}

/**
 * The weighted return curve of the Retention page. A null point leaves a gap rather than a zero, so
 * a pending offset never reads as a drop.
 *
 * @param props.horizon the last offset in days
 * @param props.lines the lines to draw, each with one value per offset
 * @param props.locale the locale percentages are formatted in
 */
export function RetentionCurve({
	horizon,
	lines,
	locale,
	emptyMessage,
	className,
}: RetentionCurveProps) {
	const containerRef = useRef<HTMLDivElement>(null)
	const latestRef = useRef({ horizon, lines, locale })
	useEffect(() => {
		latestRef.current = { horizon, lines, locale }
	})
	useLazyChart(
		containerRef,
		(container, echarts) => {
			const instance = echarts.init(container)
			const update = () => {
				const latest = latestRef.current
				const offsets = Array.from(
					{ length: latest.horizon + 1 },
					(_, offset) => `Day ${offset}`
				)
				const foreground = rgba(readToken("--foreground"))
				const muted = rgba(readToken("--muted-foreground"))
				const border = readToken("--border")
				const card = rgba(readToken("--card"))
				const palette = seriesPalette(latest.lines.length).map((color) =>
					rgba(color)
				)
				const showLegend = latest.lines.length > 1
				const percent = (value: number) =>
					formatValue(value, "percent_unit", 1, latest.locale)
				instance.setOption(
					{
						color: palette,
						backgroundColor: "transparent",
						textStyle: {
							color: muted,
							fontFamily: chartFontFamily,
							fontSize: 12,
						},
						animation: false,
						grid: {
							left: chartGridInset,
							right: chartGridInset,
							top: showLegend ? legendHeight : chartGridInset,
							bottom: 6,
							outerBoundsMode: "same",
							outerBoundsContain: "axisLabel",
						},
						legend: buildLegendOption(showLegend, "top"),
						tooltip: {
							trigger: "axis",
							padding: 0,
							backgroundColor: "transparent",
							borderWidth: 0,
							extraCssText: "box-shadow: none;",
							axisPointer: {
								type: "line",
								lineStyle: { color: rgba(border, 0.9), width: 1 },
							},
							formatter: (params: CurveTooltipParam | CurveTooltipParam[]) => {
								const points = Array.isArray(params) ? params : [params]
								const rows = points.flatMap((point) =>
									typeof point.value === "number"
										? [
												{
													name: point.seriesName,
													color: palette[point.seriesIndex],
													value: point.value,
													seriesIndex: point.seriesIndex,
												},
											]
										: []
								)
								return rows.length === 0
									? ""
									: tooltipHtml(points[0]?.name, rows, undefined, percent, {
											foreground,
											muted,
											border: rgba(border),
											card,
										})
							},
						},
						xAxis: {
							type: "category",
							data: offsets,
							boundaryGap: false,
							axisLine: { show: false },
							axisTick: { show: false },
							axisLabel: {
								color: muted,
								hideOverlap: true,
								alignMinLabel: "left",
								alignMaxLabel: "right",
								margin: 10,
							},
							splitLine: {
								show: true,
								lineStyle: { color: rgba(border, 0.35) },
							},
						},
						yAxis: {
							type: "value",
							min: 0,
							max: 1,
							axisLine: { show: false },
							axisTick: { show: false },
							axisLabel: {
								color: muted,
								margin: 8,
								formatter: (value: number) =>
									formatValue(value, "percent_unit", 0, latest.locale),
							},
							splitLine: { lineStyle: { color: rgba(border, 0.6) } },
						},
						series: latest.lines.map((line, index) => {
							const pointCount = line.values.filter(
								(value) => value !== null
							).length
							return {
								name: line.name,
								type: "line",
								data: line.values,
								symbol: (_value: unknown, params: { dataIndex: number }) =>
									linePointSymbol(
										pointCount,
										line.values[params.dataIndex - 1] == null &&
											line.values[params.dataIndex + 1] == null
									),
								connectNulls: false,
								lineStyle: { width: 2 },
								areaStyle:
									latest.lines.length === 1
										? { color: rgba(seriesPalette(1)[0], 0.12) }
										: undefined,
								z: latest.lines.length - index,
							}
						}),
					},
					{ notMerge: true, lazyUpdate: true }
				)
			}
			return {
				chart: instance,
				update,
				resize: (width, height) => {
					instance.resize({ width, height })
				},
				dispose: () => {
					instance.dispose()
				},
			}
		},
		[horizon, lines, locale]
	)
	return (
		<div
			role="img"
			aria-label="Return curve by day after first entry"
			aria-description={
				emptyMessage ??
				`Return rates through day ${horizon} for ${lines
					.slice(0, 5)
					.map((line) => line.name)
					.join(", ")}.`
			}
			className={cn(
				"relative h-full min-h-0 w-full overflow-hidden",
				className
			)}
		>
			<div ref={containerRef} className="absolute inset-0 touch-pan-y" />
			{emptyMessage !== undefined && (
				<div className="pointer-events-none absolute inset-0 flex items-center justify-center px-4">
					<p className="text-center text-sm text-muted-foreground">
						{emptyMessage}
					</p>
				</div>
			)}
		</div>
	)
}
