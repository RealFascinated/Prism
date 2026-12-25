/**
 * A number from an answer, or null when the value is missing or not finite. Unknown values stay
 * unknown: they are never read as zero.
 *
 * @param value one cell or point of an answer
 */
export function numberOrNull(value: unknown): number | null {
	return typeof value === "number" && Number.isFinite(value) ? value : null
}
