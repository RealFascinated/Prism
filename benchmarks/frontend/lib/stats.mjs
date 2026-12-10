export function median(values) {
	const sorted = values.filter((value) => Number.isFinite(value)).sort((a, b) => a - b)
	if (sorted.length === 0) {
		return null
	}
	const middle = Math.floor(sorted.length / 2)
	return sorted.length % 2 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2
}

export function summarize(values) {
	const finite = values.filter((value) => Number.isFinite(value))
	if (finite.length === 0) {
		return null
	}
	return { median: median(finite), min: Math.min(...finite), max: Math.max(...finite), n: finite.length }
}

export function percentile(values, fraction) {
	const sorted = [...values].sort((a, b) => a - b)
	if (sorted.length === 0) {
		return null
	}
	return sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * fraction))]
}

/** Summarizes every numeric leaf of an array of same-shaped run objects. */
export function summarizeRuns(runs) {
	const result = {}
	const keys = new Set(runs.flatMap((run) => Object.keys(run)))
	for (const key of keys) {
		const values = runs.map((run) => run[key])
		if (values.every((value) => typeof value === "number" || value === null || value === undefined)) {
			result[key] = summarize(values.filter((value) => typeof value === "number"))
		}
	}
	return result
}
