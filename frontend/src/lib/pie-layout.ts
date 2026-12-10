import { legendRightWidth } from "./chart-theme"
import type { LegendPosition, PieValueLabel } from "./dashboards"

export type PieLegendPlacement = "none" | "top" | "bottom" | "right"

/** Below this container height a top or bottom legend moves to the right so the ring is not squashed. */
export const pieLegendMinHeight = 160

/**
 * Where the legend is drawn. It shows for every slice count, including one,
 * and never disappears for lack of space: a short panel moves it to the right,
 * where it scrolls.
 */
export function pieLegendPlacement(
	legend: LegendPosition,
	height: number
): PieLegendPlacement {
	if (legend === "hidden") {
		return "none"
	}
	return legend === "right" || height < pieLegendMinHeight ? "right" : legend
}

/**
 * Centre of the ring as `[x, y]` ECharts positions. A right legend reserves
 * `legendRightWidth` px, so the ring is centred in what is left; a top or
 * bottom legend shifts it away from the legend. An unknown (infinite) width
 * centres the ring until the container has been measured.
 */
export function pieCenter(
	placement: PieLegendPlacement,
	width: number
): [string | number, string] {
	if (placement === "right" && Number.isFinite(width)) {
		return [Math.max(0, (width - legendRightWidth) / 2), "50%"]
	}
	return [
		"50%",
		placement === "top" ? "56%" : placement === "bottom" ? "44%" : "50%",
	]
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
