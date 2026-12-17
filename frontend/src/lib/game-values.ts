/** Row label for data with no join domain; a real row, not a missing value. */
export const unattributedLabel = "Unattributed"

/** Row label for data with no country; a real row, not a missing value. */
export const unknownLabel = "Unknown"

/**
 * A ratio of two counts. Null when either side is unknown or the denominator is zero, so an
 * unknown or empty base never reads as 0%.
 */
export function ratioOf(
	numerator: number | null,
	denominator: number | null
): number | null {
	if (numerator === null || denominator === null || denominator === 0) {
		return null
	}
	return numerator / denominator
}

/**
 * Whether the newest data point is older than the threshold. An unknown newest time is not
 * reported as stale, because nothing shows it is old.
 *
 * @param newestSeconds epoch seconds of the newest data point, or null when unknown
 * @param nowMilliseconds the time the page resolved its range at, epoch milliseconds
 * @param thresholdMilliseconds how old the newest data may be before it is stale
 */
export function isStale(
	newestSeconds: number | null,
	nowMilliseconds: number,
	thresholdMilliseconds: number
): boolean {
	if (newestSeconds === null) {
		return false
	}
	return nowMilliseconds - newestSeconds * 1000 > thresholdMilliseconds
}

/** Whether the pack lists a preset ID; an absent preset is off, not zero. */
export function hasPreset(
	presets: readonly { id?: string }[],
	presetId: string
): boolean {
	return presets.some((preset) => preset.id === presetId)
}

/**
 * The rows that match the selected filter values. Nothing selected keeps every row.
 *
 * @param getValue the filter value of a row, such as its server or domain
 */
export function narrowRows<TRow>(
	rows: readonly TRow[],
	getValue: (row: TRow) => string,
	selected: readonly string[]
): TRow[] {
	if (selected.length === 0) {
		return [...rows]
	}
	return rows.filter((row) => selected.includes(getValue(row)))
}

const platformNames: Record<string, string> = {
	java: "Java",
	bedrock: "Bedrock",
}

/**
 * The display name of a platform value; a value without a name shows as sent.
 *
 * @param value the platform the backend reports, such as `java`
 */
export function platformName(value: string): string {
	return platformNames[value] ?? value
}

/**
 * The name of a country code in the page locale. Anything that is not a code the browser can name
 * shows as sent, so group rows such as Unknown keep their label.
 *
 * @param code the ISO 3166 alpha-2 code
 * @param locale the page locale
 */
export function countryName(code: string, locale: string): string {
	if (!/^[A-Z]{2}$/.test(code)) {
		return code
	}
	try {
		return new Intl.DisplayNames([locale], { type: "region" }).of(code) ?? code
	} catch {
		return code
	}
}
