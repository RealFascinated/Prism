import { z } from "zod"
import { formatRangeBound } from "./format"

export type TimeRange = { from: string; to: string }

export type TimeUnit = "m" | "h" | "d" | "w"

const unitMs: Record<TimeUnit, number> = {
	m: 60_000,
	h: 3_600_000,
	d: 86_400_000,
	w: 604_800_000,
}

const unitNames: Record<TimeUnit, string> = {
	m: "minute",
	h: "hour",
	d: "day",
	w: "week",
}

/** Longest range the query API accepts. */
export const maxRangeDays = 400
export const maxRangeMs = maxRangeDays * unitMs.d

export const defaultTimeRange: TimeRange = { from: "now-7d", to: "now" }

/** Validates the `from` and `to` search params; a bad value is dropped so the page default applies. */
export const timeRangeSearchSchema = z.object({
	from: z.string().optional().catch(undefined),
	to: z.string().optional().catch(undefined),
})

export type TimeRangeSearch = z.infer<typeof timeRangeSearchSchema>

const relativePattern = /^now(?:-(\d+)([mhdw]))?(?:\/([mhdw]))?$/
const localPattern = /^(\d{4})-(\d{2})-(\d{2})(?:[ T](\d{2}):(\d{2}))?$/
const isoPattern =
	/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2})$/

/** UTC start of the given unit: minute, hour, day, or week (Monday). */
function startOf(date: Date, unit: TimeUnit): Date {
	const start = new Date(date)
	start.setUTCSeconds(0, 0)
	if (unit === "m") {
		return start
	}
	start.setUTCMinutes(0)
	if (unit === "h") {
		return start
	}
	start.setUTCHours(0)
	if (unit === "w") {
		start.setUTCDate(start.getUTCDate() - ((start.getUTCDay() + 6) % 7))
	}
	return start
}

/**
 * Parses one end of a range: `now`, `now-30m`, `now-1d/d` (rounded down to
 * the start of the UTC day, `w` is the Monday-based week), `YYYY-MM-DD HH:mm`
 * in UTC, or an ISO 8601 instant with an offset.
 *
 * @returns the instant, or null when the text isn't one of those forms
 */
export function parseTimePoint(text: string, now: Date): Date | null {
	const value = text.trim()
	const relative = relativePattern.exec(value)
	if (relative) {
		let point = new Date(now)
		if (relative[1]) {
			point = new Date(
				now.getTime() - Number(relative[1]) * unitMs[relative[2] as TimeUnit]
			)
		}
		return relative[3] ? startOf(point, relative[3] as TimeUnit) : point
	}
	const local = localPattern.exec(value)
	if (local) {
		const [, year, month, day, hour = "0", minute = "0"] = local
		const point = new Date(
			Date.UTC(
				Number(year),
				Number(month) - 1,
				Number(day),
				Number(hour),
				Number(minute)
			)
		)
		const valid =
			point.getUTCMonth() === Number(month) - 1 &&
			point.getUTCDate() === Number(day) &&
			Number(hour) < 24 &&
			Number(minute) < 60
		return valid ? point : null
	}
	if (isoPattern.test(value)) {
		const point = new Date(value)
		return Number.isNaN(point.getTime()) ? null : point
	}
	return null
}

/**
 * Whether a range end can be saved as a dashboard's default time: `now`,
 * `now-30m` or an ISO 8601 instant with an offset. Rounding (`now/d`) and the
 * picker's `YYYY-MM-DD HH:mm` form are rejected, as the saved definition does not accept them.
 */
export function isStorableTimePoint(text: string): boolean {
	const relative = relativePattern.exec(text)
	if (relative) {
		return !relative[3]
	}
	return isoPattern.test(text) && !Number.isNaN(new Date(text).getTime())
}

export function isRelative(text: string): boolean {
	return relativePattern.test(text.trim())
}

/** Resolves both ends against `now`; null when either end can't be parsed. */
export function resolveTimeRange(
	range: TimeRange,
	now: Date
): { from: Date; to: Date } | null {
	const from = parseTimePoint(range.from, now)
	const to = parseTimePoint(range.to, now)
	return from && to ? { from, to } : null
}

export type TimeRangeErrors = { from?: string; to?: string; range?: string }

/** The plain-language problems with a range, empty when it can be used. */
export function validateTimeRange(
	range: TimeRange,
	now: Date
): TimeRangeErrors {
	const errors: TimeRangeErrors = {}
	const from = parseTimePoint(range.from, now)
	const to = parseTimePoint(range.to, now)
	if (!from) {
		errors.from = "Enter a date like 2026-01-31 10:00 or a time like now-7d."
	}
	if (!to) {
		errors.to = "Enter a date like 2026-01-31 10:00 or a time like now."
	}
	if (!from || !to) {
		return errors
	}
	if (to.getTime() > now.getTime()) {
		errors.to = "To can't be in the future."
	} else if (from.getTime() >= to.getTime()) {
		errors.range = "From must be before To."
	} else if (to.getTime() - from.getTime() > maxRangeMs) {
		errors.range = `The range can be at most ${maxRangeDays} days.`
	}
	return errors
}

export function hasErrors(errors: TimeRangeErrors): boolean {
	return !!(errors.from || errors.to || errors.range)
}

/** Uses the range from the page's search params when it is valid, else the fallback. */
export function rangeFromSearch(
	search: TimeRangeSearch,
	fallback: TimeRange,
	now: Date
): TimeRange {
	const range = {
		from: search.from ?? fallback.from,
		to: search.to ?? fallback.to,
	}
	return hasErrors(validateTimeRange(range, now)) ? fallback : range
}

export type QuickRange = { label: string; from: string; to: string }

export const quickRanges: QuickRange[] = [
	{ label: "Last 5 minutes", from: "now-5m", to: "now" },
	{ label: "Last 15 minutes", from: "now-15m", to: "now" },
	{ label: "Last 30 minutes", from: "now-30m", to: "now" },
	{ label: "Last 1 hour", from: "now-1h", to: "now" },
	{ label: "Last 3 hours", from: "now-3h", to: "now" },
	{ label: "Last 6 hours", from: "now-6h", to: "now" },
	{ label: "Last 12 hours", from: "now-12h", to: "now" },
	{ label: "Last 24 hours", from: "now-24h", to: "now" },
	{ label: "Last 2 days", from: "now-2d", to: "now" },
	{ label: "Last 7 days", from: "now-7d", to: "now" },
	{ label: "Last 30 days", from: "now-30d", to: "now" },
	{ label: "Last 90 days", from: "now-90d", to: "now" },
	{ label: "Last 6 months", from: "now-180d", to: "now" },
	{ label: "Today so far", from: "now/d", to: "now" },
	{ label: "Yesterday", from: "now-1d/d", to: "now/d" },
	{ label: "This week so far", from: "now/w", to: "now" },
	{ label: "Previous week", from: "now-1w/w", to: "now/w" },
]

export function findQuickRange(range: TimeRange): QuickRange | undefined {
	return quickRanges.find(
		(quick) => quick.from === range.from && quick.to === range.to
	)
}

function plural(count: number, unit: TimeUnit): string {
	return `${count} ${unitNames[unit]}${count === 1 ? "" : "s"}`
}

/** The trigger label: "Last 7 days" for relative ranges, "Dec 3, 10:00 → Dec 9, 10:00 UTC" otherwise. */
export function formatTimeRange(
	range: TimeRange,
	now: Date,
	locale: string
): string {
	const quick = findQuickRange(range)
	if (quick) {
		return quick.label
	}
	const relative = /^now-(\d+)([mhdw])$/.exec(range.from)
	if (relative && range.to === "now") {
		return `Last ${plural(Number(relative[1]), relative[2] as TimeUnit)}`
	}
	const resolved = resolveTimeRange(range, now)
	if (!resolved) {
		return "Invalid time range"
	}
	const sameYear =
		resolved.from.getUTCFullYear() === now.getUTCFullYear() &&
		resolved.to.getUTCFullYear() === now.getUTCFullYear()
	const from = formatRangeBound(resolved.from, locale, !sameYear)
	const to = formatRangeBound(resolved.to, locale, !sameYear)
	return `${from} → ${to} UTC`
}

function pad(value: number): string {
	return String(value).padStart(2, "0")
}

/** UTC `YYYY-MM-DD HH:mm`, the absolute form the picker's inputs accept. */
export function formatUtcInput(date: Date): string {
	return `${date.getUTCFullYear()}-${pad(date.getUTCMonth() + 1)}-${pad(date.getUTCDate())} ${pad(date.getUTCHours())}:${pad(date.getUTCMinutes())}`
}

/** The text a range end shows in the picker's inputs: relative forms stay as written. */
export function toInputText(point: string, now: Date): string {
	if (isRelative(point)) {
		return point
	}
	const parsed = parseTimePoint(point, now)
	return parsed ? formatUtcInput(parsed) : point
}

/** The value stored in the URL: relative forms as written, absolute ones as UTC instants. */
export function toStoredPoint(text: string, now: Date): string {
	const value = text.trim()
	if (isRelative(value)) {
		return value
	}
	return (parseTimePoint(value, now) ?? now).toISOString()
}

/** The calendar widget works in browser-local days; this is the local date showing the same year, month and day as the UTC `date`. */
export function toCalendarDay(date: Date): Date {
	return new Date(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate())
}

/** The UTC instant at the given clock time on the UTC day a calendar widget's local `day` shows. */
export function fromCalendarDay(
	day: Date,
	hours: number,
	minutes: number
): Date {
	return new Date(
		Date.UTC(day.getFullYear(), day.getMonth(), day.getDate(), hours, minutes)
	)
}

/** The same range moved back or forward by its own length; null when forward would pass `now`. */
export function shiftTimeRange(
	range: TimeRange,
	direction: "back" | "forward",
	now: Date
): TimeRange | null {
	const resolved = resolveTimeRange(range, now)
	if (!resolved) {
		return null
	}
	const span = resolved.to.getTime() - resolved.from.getTime()
	const offset = direction === "back" ? -span : span
	const to = resolved.to.getTime() + offset
	if (to > now.getTime()) {
		return null
	}
	return {
		from: new Date(resolved.from.getTime() + offset).toISOString(),
		to: new Date(to).toISOString(),
	}
}

function relativeDuration(milliseconds: number): string {
	for (const unit of ["w", "d", "h"] as const) {
		if (milliseconds % unitMs[unit] === 0) {
			return `${milliseconds / unitMs[unit]}${unit}`
		}
	}
	return `${Math.max(1, Math.round(milliseconds / unitMs.m))}m`
}

/**
 * Doubles the window around its centre, capped at the maximum range. A window
 * that would end after `now` is moved back to end at `now`; a range ending at
 * `now` stays relative. Null when the range is already at the maximum.
 */
export function zoomOutTimeRange(
	range: TimeRange,
	now: Date
): TimeRange | null {
	const resolved = resolveTimeRange(range, now)
	if (!resolved) {
		return null
	}
	const span = resolved.to.getTime() - resolved.from.getTime()
	if (span >= maxRangeMs) {
		return null
	}
	const newSpan = Math.min(span * 2, maxRangeMs)
	if (range.to === "now") {
		return { from: `now-${relativeDuration(newSpan)}`, to: "now" }
	}
	const centre = resolved.from.getTime() + span / 2
	const to = Math.min(centre + newSpan / 2, now.getTime())
	return {
		from: new Date(to - newSpan).toISOString(),
		to: new Date(to).toISOString(),
	}
}

const intervalNames: Record<string, string> = {
	"1s": "second",
	"2s": "2 seconds",
	"5s": "5 seconds",
	"10s": "10 seconds",
	"15s": "15 seconds",
	"30s": "30 seconds",
	"1m": "minute",
	"2m": "2 minutes",
	"5m": "5 minutes",
	"10m": "10 minutes",
	"15m": "15 minutes",
	"30m": "30 minutes",
	"1h": "hour",
	"2h": "2 hours",
	"3h": "3 hours",
	"6h": "6 hours",
	"12h": "12 hours",
	"1d": "day",
}

export function intervalName(interval: string): string {
	return intervalNames[interval] ?? "bucket"
}
