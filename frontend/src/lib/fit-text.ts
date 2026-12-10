/**
 * Scale factor (0 to 1] that makes text of `naturalWidth` fit in `availableWidth`.
 * Glyph width grows linearly with font size, so one ratio is enough and no
 * per-character estimate is needed.
 */
export function fitScale(naturalWidth: number, availableWidth: number) {
	if (
		naturalWidth <= 0 ||
		availableWidth <= 0 ||
		naturalWidth <= availableWidth
	) {
		return 1
	}
	return availableWidth / naturalWidth
}
