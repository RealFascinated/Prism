/**
 * Whether a custom range has neither end filled in. Deleting with no bounds would
 * remove the metric's whole history, so the delete waits for at least one end.
 */
export function isCustomRangeEmpty(
	customFrom: string,
	customTo: string
): boolean {
	return !customFrom && !customTo
}

/**
 * Whether the chosen label filter has a value to filter by. A key picked while its
 * values are loading, failed or empty has none, and the delete must not run without the label.
 */
export function isLabelFilterReady({
	labelChosen,
	valuesLoaded,
	value,
}: {
	labelChosen: boolean
	valuesLoaded: boolean
	value: string
}): boolean {
	return !labelChosen || (valuesLoaded && value !== "")
}
