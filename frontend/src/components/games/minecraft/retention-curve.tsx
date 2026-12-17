import { useEffect, useRef } from "react"
import { cn } from "cn"
import { formatValue } from "@/lib/formats"
import { useLazyChart } from "@/lib/use-lazy-chart"

/** One line of the return curve: the retained share at each offset, null where nothing is settled. */
export type CurveLine = {
	name: string
	values: (number | null)[]
}

type RetentionCurveProps = {
	/** The last offset in days; the x axis runs from day 0 to it. */
	horizon: number
	lines: readonly CurveLine[]
	locale: string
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
				instance.setOption(
					{
						animation: false,
						grid: {
							left: 8,
							right: 16,
							top: latest.lines.length > 1 ? 32 : 16,
							bottom: 24,
							containLabel: true,
						},
						legend: {
							show: latest.lines.length > 1,
							top: 0,
						},
						tooltip: {
							trigger: "axis",
							valueFormatter: (value: unknown) =>
								typeof value === "number"
									? formatValue(value, "percent_unit", 1, latest.locale)
									: "–",
						},
						xAxis: {
							type: "category",
							data: offsets,
							boundaryGap: false,
						},
						yAxis: {
							type: "value",
							min: 0,
							max: 1,
							axisLabel: {
								formatter: (value: number) =>
									formatValue(value, "percent_unit", 0, latest.locale),
							},
						},
						series: latest.lines.map((line) => ({
							name: line.name,
							type: "line",
							data: line.values,
							showSymbol: false,
							connectNulls: false,
						})),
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
			className={cn("relative h-72 min-h-0 w-full overflow-hidden", className)}
		>
			<div ref={containerRef} className="absolute inset-0 touch-pan-y" />
		</div>
	)
}
