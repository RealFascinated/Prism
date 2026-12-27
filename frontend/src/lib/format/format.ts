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

/**
 * A tick label of a chart's time axis: the date at midnight, the time of day otherwise.
 *
 * @param stepSeconds distance between two ticks; seconds are shown when it is under a minute
 */
export function formatAxisTime(
	milliseconds: number,
	locale: string,
	stepSeconds: number,
	withYear: boolean
) {
	if (milliseconds % 86_400_000 === 0) {
		return dateFormat(locale, {
			month: "short",
			day: "numeric",
			...(withYear && { year: "numeric" }),
		}).format(milliseconds)
	}
	return dateFormat(locale, {
		hour: "2-digit",
		minute: "2-digit",
		...(bucketNeedsSeconds(stepSeconds) && { second: "2-digit" }),
		hourCycle: "h23",
	}).format(milliseconds)
}

/** Times newer than this read as relative ("5 minutes ago"); older ones show their date. */
const relativeWindowMs = 30 * 86_400_000

/** Relative units from the largest down, with their length in milliseconds. */
const relativeUnits: readonly [Intl.RelativeTimeFormatUnit, number][] = [
	["week", 7 * 86_400_000],
	["day", 86_400_000],
	["hour", 3_600_000],
	["minute", 60_000],
	["second", 1000],
]

const relativeFormats = new Map<string, Intl.RelativeTimeFormat>()

/**
 * An instant as people read a recent time: relative to now within the last 30 days, in the
 * largest unit that fits ("3 hours ago", "yesterday"), and as a date and time beyond that.
 *
 * @param value the instant, as ISO-8601 or epoch milliseconds
 * @param now the current time in epoch milliseconds
 */
export function formatRelativeTime(
	value: string | number,
	now: number,
	locale: string
): string {
	const instant = new Date(value).getTime()
	const elapsed = instant - now
	if (Math.abs(elapsed) >= relativeWindowMs) {
		return formatRangeBound(
			new Date(instant),
			locale,
			new Date(instant).getUTCFullYear() !== new Date(now).getUTCFullYear()
		)
	}
	let format = relativeFormats.get(locale)
	if (!format) {
		format = new Intl.RelativeTimeFormat(locale, { numeric: "auto" })
		relativeFormats.set(locale, format)
	}
	for (const [unit, length] of relativeUnits) {
		if (Math.abs(elapsed) >= length) {
			return format.format(Math.trunc(elapsed / length), unit)
		}
	}
	return format.format(0, "second")
}
