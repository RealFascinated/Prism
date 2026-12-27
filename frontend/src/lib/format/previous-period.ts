/**
 * A previous-period line drawn dashed over the current series it matches through `previousOf`.
 * Its values line up with the current buckets by index.
 */
export type PreviousPeriodSeries = {
	name: string
	previousOf: string
	values: (number | null)[]
}

/**
 * Fits the previous period's values to the current bucket count by index, so bucket N of both
 * periods sits at the same x position. A shorter series is padded with null and a longer one is cut.
 *
 * @param values the previous period's values, one per bucket from its start
 * @param bucketCount the number of buckets in the current period
 * @returns exactly `bucketCount` values
 */
export function alignToBuckets(
	values: readonly (number | null)[],
	bucketCount: number
): (number | null)[] {
	return Array.from(
		{ length: bucketCount },
		(_, bucket) => values[bucket] ?? null
	)
}

/**
 * The dashed overlay for one current line.
 *
 * @param name the current line's name, which the overlay matches through `previousOf`
 * @param values the previous period's values for that line
 * @param bucketCount the number of buckets in the current period
 */
export function previousPeriodSeries(
	name: string,
	values: readonly (number | null)[],
	bucketCount: number
): PreviousPeriodSeries {
	return {
		name: `${name} (previous period)`,
		previousOf: name,
		values: alignToBuckets(values, bucketCount),
	}
}

/**
 * The dashed overlay for a stacked bar chart: the previous period's per-bucket total across all
 * of its series. A bucket is null when no series has a value there, so a gap is never drawn as zero.
 * The overlay matches no current series, so the chart draws it in the muted colour.
 *
 * @param seriesValues every previous-period series of the chart, one value array each
 * @param bucketCount the number of buckets in the current period
 */
export function previousPeriodTotal(
	seriesValues: readonly (readonly (number | null)[])[],
	bucketCount: number
): PreviousPeriodSeries {
	const aligned = seriesValues.map((values) =>
		alignToBuckets(values, bucketCount)
	)
	const totals = Array.from({ length: bucketCount }, (_, bucket) => {
		let total: number | null = null
		for (const values of aligned) {
			const value = values[bucket]
			if (value !== null) {
				total = (total ?? 0) + value
			}
		}
		return total
	})
	return {
		name: "Total (previous period)",
		previousOf: "Total",
		values: totals,
	}
}
