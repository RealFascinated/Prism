import { legendHeight, legendRightWidth } from "@/lib/charts/chart-theme"
import type { LegendPosition, PieValueLabel } from "@/lib/dashboard/dashboards"

type PieLegendPlacement = "none" | "top" | "bottom" | "right"

export type PieBox = { x: number; y: number; width: number; height: number }

export type PieLayout = {
	placement: PieLegendPlacement
	/** Area the legend occupies, or null when it is hidden. */
	legendBox: PieBox | null
	/** Area left for the ring and its slice labels. */
	plotBox: PieBox
	center: [number, number]
	innerRadius: number
	outerRadius: number
	/** Lines each slice label takes; 0 when labels are off or do not fit. */
	labelLines: 0 | 1 | 2
	/** Width in px a slice label may take before it is truncated. */
	labelWidth: number
}

/** Below this container width a right legend moves to the bottom so the ring keeps room. */
const pieRightLegendMinWidth = 360

/** Below this container height a top or bottom legend moves to the right so the ring is not squashed. */
const pieLegendMinHeight = 160

/** Smallest outer radius in px at which slice labels are still drawn around the ring. */
const minLabeledRadius = 56

/** Gap in px between the ring (hover growth included) and the plot box edge. */
const ringMargin = 6

/** Length in px of the two segments of a slice label line, and the label text width. */
const labelLineLength = 16
const labelTextWidth = 80

/** Inner radius of a donut as a share of the outer radius. */
const donutHoleRatio = 2 / 3

function plotBoxFor(
	placement: PieLegendPlacement,
	width: number,
	height: number
): { plotBox: PieBox; legendBox: PieBox | null } {
	switch (placement) {
		case "right":
			return {
				plotBox: {
					x: 0,
					y: 0,
					width: Math.max(0, width - legendRightWidth),
					height,
				},
				legendBox: {
					x: Math.max(0, width - legendRightWidth),
					y: 0,
					width: Math.min(width, legendRightWidth),
					height,
				},
			}
		case "top":
			return {
				plotBox: {
					x: 0,
					y: legendHeight,
					width,
					height: Math.max(0, height - legendHeight),
				},
				legendBox: {
					x: 0,
					y: 0,
					width,
					height: Math.min(height, legendHeight),
				},
			}
		case "bottom":
			return {
				plotBox: {
					x: 0,
					y: 0,
					width,
					height: Math.max(0, height - legendHeight),
				},
				legendBox: {
					x: 0,
					y: Math.max(0, height - legendHeight),
					width,
					height: Math.min(height, legendHeight),
				},
			}
		default:
			return { plotBox: { x: 0, y: 0, width, height }, legendBox: null }
	}
}

/**
 * Where the legend goes. A right legend moves to the bottom on a narrow
 * container, and a top or bottom legend moves to the right on a short but wide
 * one, so the ring always keeps room. It never disappears for lack of space.
 */
export function pieLegendPlacement(
	legend: LegendPosition,
	width: number,
	height: number
): PieLegendPlacement {
	if (legend === "hidden") {
		return "none"
	}
	if (legend === "right") {
		return width < pieRightLegendMinWidth ? "bottom" : "right"
	}
	return height < pieLegendMinHeight && width >= pieRightLegendMinWidth
		? "right"
		: legend
}

/**
 * Sizes the ring and its legend from the measured container so that nothing
 * overflows it. The ring is the largest circle that fits the plot box, minus
 * room for outside slice labels; when that leaves too small a ring the labels
 * are dropped (the legend and tooltip still name every slice).
 *
 * @param labelLines lines per slice label the caller wants, 0 for none
 */
export function pieLayout(options: {
	legend: LegendPosition
	width: number
	height: number
	donut: boolean
	labelLines: 0 | 1 | 2
}): PieLayout {
	const { legend, width, height, donut } = options
	const placement = pieLegendPlacement(legend, width, height)
	const { plotBox, legendBox } = plotBoxFor(placement, width, height)

	const radiusFor = (labelLines: 0 | 1 | 2) => {
		const horizontalMargin =
			labelLines === 0 ? 0 : labelLineLength + labelTextWidth
		const verticalMargin =
			labelLines === 0 ? 0 : labelLineLength / 2 + labelLines * 7
		return Math.floor(
			Math.max(
				0,
				Math.min(
					(plotBox.width - 2 * horizontalMargin) / 2,
					(plotBox.height - 2 * verticalMargin) / 2
				) - ringMargin
			)
		)
	}
	let labelLines = options.labelLines
	let outerRadius = radiusFor(labelLines)
	if (labelLines !== 0 && outerRadius < minLabeledRadius) {
		labelLines = 0
		outerRadius = radiusFor(0)
	}

	return {
		placement,
		legendBox,
		plotBox,
		center: [plotBox.x + plotBox.width / 2, plotBox.y + plotBox.height / 2],
		innerRadius: donut ? Math.round(outerRadius * donutHoleRatio) : 0,
		outerRadius,
		labelLines,
		labelWidth: labelTextWidth,
	}
}

/**
 * The text beside a slice. Without a legend the slice name is always included,
 * with its percent unless `show_values` picks something else; with a legend
 * only the chosen `show_values` is shown.
 */
export function pieSliceLabel(
	showValues: PieValueLabel | undefined,
	legendVisible: boolean,
	parts: { name: string; amount: string; percent: string }
): string | undefined {
	const figures = showValues
		? {
				value: parts.amount,
				percent: parts.percent,
				both: `${parts.amount} (${parts.percent})`,
			}[showValues]
		: legendVisible
			? undefined
			: parts.percent
	if (figures === undefined) {
		return undefined
	}
	return legendVisible ? figures : `${parts.name}\n${figures}`
}
