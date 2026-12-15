import type { ColorScale } from "./dashboards"

type DistributionResponse = {
	timestamps?: number[]
	value_bounds?: number[]
	cells?: number[][]
}

export type HeatmapData = {
	timestamps: number[]
	/** Ascending column edges; column `i` covers values above `bounds[i]` up to `bounds[i + 1]`. */
	bounds: number[]
	/** `[time index, value column, observations]`, only for the non-empty cells. */
	cells: [number, number, number][]
	maxObservations: number
}

/** The cells of a distribution response, or undefined when there were no observations. */
export function toHeatmapData(
	response: DistributionResponse
): HeatmapData | undefined {
	const timestamps = response.timestamps ?? []
	const bounds = response.value_bounds ?? []
	const cells = (response.cells ?? []).map(
		([timeIndex, column, observations]) =>
			[timeIndex, column, observations] as [number, number, number]
	)
	if (cells.length === 0 || bounds.length < 2) {
		return undefined
	}
	return {
		timestamps,
		bounds,
		cells,
		maxObservations: cells.reduce(
			(highest, [, , observations]) => Math.max(highest, observations),
			0
		),
	}
}

/** The lower and upper edge of a value column. */
export function columnRange(
	bounds: number[],
	column: number
): [number, number] {
	return [bounds[column], bounds[column + 1]]
}

/** Opaque RGB of the strongest cell; weaker cells fade towards the panel background. */
export const colorScaleRgb: Record<
	ColorScale,
	{ red: number; green: number; blue: number }
> = {
	blue: { red: 59, green: 130, blue: 246 },
	green: { red: 34, green: 197, blue: 94 },
	orange: { red: 249, green: 115, blue: 22 },
	red: { red: 239, green: 68, blue: 68 },
	purple: { red: 168, green: 85, blue: 247 },
	gray: { red: 115, green: 115, blue: 115 },
}
