import type { PieLegend, PieValueLabel } from "./dashboards"

export type PieLegendPlacement = "none" | "top" | "right"

/** Below this container height a bottom legend moves to the right so the ring is not squashed. */
export const pieLegendMinHeight = 160

/**
 * Where the legend is drawn. It shows for every slice count, including one,
 * and never disappears for lack of space: a short panel moves it to the right,
 * where it scrolls.
 */
export function pieLegendPlacement(
	legend: PieLegend,
	height: number
): PieLegendPlacement {
	if (legend === "hidden") {
		return "none"
	}
	return legend === "right" || height < pieLegendMinHeight ? "right" : "top"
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
