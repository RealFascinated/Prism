export type ChangeTone = "positive" | "negative" | "neutral"

/**
 * The colour tone of a stat's comparison line. Judged on the change as it is displayed (one decimal), so
 * "+0.0%" stays neutral; an unavailable or non-finite comparison is neutral too.
 */
export function changeTone(
	current: number | null,
	previous: number | null
): ChangeTone {
	if (current === null || previous === null || previous === 0) {
		return "neutral"
	}
	const change = ((current - previous) / Math.abs(previous)) * 100
	if (!Number.isFinite(change)) {
		return "neutral"
	}
	const shown = Math.round(change * 10)
	if (shown > 0) {
		return "positive"
	}
	return shown < 0 ? "negative" : "neutral"
}

export const changeToneClass: Record<ChangeTone, string> = {
	positive: "text-success",
	negative: "text-destructive",
	neutral: "text-muted-foreground",
}
