const dateFormats = new Map<string, Intl.DateTimeFormat>()

/**
 * Absolute times are always formatted in UTC: the server and the browser then
 * render the same text for the same instant, so there is nothing to mismatch on
 * hydration. Intl instances are costly to build, so one per locale and options is reused.
 */
function dateFormat(locale: string, options: Intl.DateTimeFormatOptions) {
	const key = `${locale}|${JSON.stringify(options)}`
	let format = dateFormats.get(key)
	if (!format) {
		format = new Intl.DateTimeFormat(locale, { ...options, timeZone: "UTC" })
		dateFormats.set(key, format)
	}
	return format
}

/** The date a record was created or changed, or "Never" when there is none. */
export function formatDate(value: string | undefined, locale: string) {
	if (!value) {
		return "Never"
	}
	return dateFormat(locale, {
		year: "numeric",
		month: "short",
		day: "numeric",
	}).format(new Date(value))
}

/** A full date and time to the second, for hover details. */
export function formatDateTime(value: string | number, locale: string) {
	return `${dateFormat(locale, {
		year: "numeric",
		month: "short",
		day: "numeric",
		hour: "2-digit",
		minute: "2-digit",
		second: "2-digit",
		hour12: false,
	}).format(new Date(value))} UTC`
}

/** One end of an absolute time range; the year is shown only for ranges outside the current year. */
export function formatRangeBound(
	date: Date,
	locale: string,
	withYear: boolean
) {
	return dateFormat(locale, {
		...(withYear && { year: "numeric" }),
		month: "short",
		day: "numeric",
		hour: "2-digit",
		minute: "2-digit",
		hour12: false,
	}).format(date)
}

/** Time of day to the minute, in 24-hour form. */
export function formatClockTime(milliseconds: number, locale: string) {
	return dateFormat(locale, {
		hour: "2-digit",
		minute: "2-digit",
		hour12: false,
	}).format(milliseconds)
}

/** Whether buckets of this size need seconds to tell neighbouring points apart. */
export function bucketNeedsSeconds(bucketSeconds: number) {
	return bucketSeconds % 60 !== 0
}

/** The header of a chart tooltip; seconds are included when the buckets are not whole minutes. */
export function formatTooltipTime(
	milliseconds: number,
	locale: string,
	bucketSeconds: number
) {
	return dateFormat(locale, {
		month: "short",
		day: "numeric",
		hour: "numeric",
		minute: "2-digit",
		...(bucketNeedsSeconds(bucketSeconds) && { second: "2-digit" }),
	}).format(milliseconds)
}
