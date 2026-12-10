const barFillRatio = 0.8
const maxBarPixels = 24

/**
 * Width of a bar derived from the query interval instead of the data, because ECharts guesses the
 * width from the closest pair of points and a lone point (or one far from the rest) gets a bar
 * that spans most of the plot.
 *
 * @param plotPixels drawn width of the x axis
 * @param spanSeconds time covered by the x axis
 * @param bucketSeconds width of one bucket
 * @return width in pixels, at least 1
 */
export function barWidthPixels(
	plotPixels: number,
	spanSeconds: number,
	bucketSeconds: number
): number {
	if (spanSeconds <= 0 || plotPixels <= 0) {
		return 1
	}
	const bucketPixels = (plotPixels * bucketSeconds) / spanSeconds
	return Math.max(1, Math.min(maxBarPixels, bucketPixels * barFillRatio))
}
