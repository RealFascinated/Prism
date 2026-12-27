/**
 * A number from an answer, or null when the value is missing or not finite. Unknown values stay
 * unknown: they are never read as zero.
 *
 * @param value one cell or point of an answer
 */
export function numberOrNull(value: unknown): number | null {
	return typeof value === "number" && Number.isFinite(value) ? value : null
}

/** The sum of the known values, or null when none is known, so missing data never reads as zero. */
export function sumOrNull(values: readonly (number | null)[]): number | null {
	const known = values.filter((value): value is number => value !== null)
	return known.length === 0
		? null
		: known.reduce((total, value) => total + value, 0)
}
