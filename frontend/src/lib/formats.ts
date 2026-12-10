import { formatDateTime } from "./format"

export const formatIds = [
	"none",
	"number",
	"short",
	"percent",
	"percent_unit",
	"bytes",
	"bytes_si",
	"bits",
	"bits_si",
	"bytes_per_second",
	"bits_per_second",
	"duration_ms",
	"duration_s",
	"milliseconds",
	"seconds",
	"currency_usd",
	"currency_eur",
	"currency_gbp",
	"scientific",
	"datetime",
] as const

export type FormatId = (typeof formatIds)[number]

export const maxDecimals = 10

export const formatLabels: Record<FormatId, string> = {
	none: "None",
	number: "Number",
	short: "Short (1.2K)",
	percent: "Percent (0-100)",
	percent_unit: "Percent (0.0-1.0)",
	bytes: "Bytes (IEC)",
	bytes_si: "Bytes (SI)",
	bits: "Bits (IEC)",
	bits_si: "Bits (SI)",
	bytes_per_second: "Bytes per second (IEC)",
	bits_per_second: "Bits per second (SI)",
	duration_ms: "Duration (from ms)",
	duration_s: "Duration (from s)",
	milliseconds: "Milliseconds",
	seconds: "Seconds",
	currency_usd: "US dollars ($)",
	currency_eur: "Euros (€)",
	currency_gbp: "Pounds (£)",
	scientific: "Scientific",
	datetime: "Date and time (from ms)",
}

/** Format ids in the order and groups the editor lists them. */
export const formatGroups: { label: string; formats: FormatId[] }[] = [
	{
		label: "Misc",
		formats: [
			"none",
			"number",
			"short",
			"percent",
			"percent_unit",
			"scientific",
		],
	},
	{ label: "Data", formats: ["bytes", "bytes_si", "bits", "bits_si"] },
	{ label: "Data rate", formats: ["bytes_per_second", "bits_per_second"] },
	{
		label: "Time",
		formats: [
			"duration_ms",
			"duration_s",
			"milliseconds",
			"seconds",
			"datetime",
		],
	},
	{
		label: "Currency",
		formats: ["currency_usd", "currency_eur", "currency_gbp"],
	},
]

export function isFormatId(value: unknown): value is FormatId {
	return (formatIds as readonly string[]).includes(value as string)
}

const placeholder = "–"

const currencyCodes: Partial<Record<FormatId, string>> = {
	currency_usd: "USD",
	currency_eur: "EUR",
	currency_gbp: "GBP",
}

type ScaledUnits = { base: number; units: readonly string[]; suffix?: string }

const scaledFormats: Partial<Record<FormatId, ScaledUnits>> = {
	short: { base: 1000, units: ["", "K", "M", "B", "T"] },
	bytes: { base: 1024, units: ["B", "KiB", "MiB", "GiB", "TiB", "PiB"] },
	bytes_si: { base: 1000, units: ["B", "kB", "MB", "GB", "TB", "PB"] },
	bits: { base: 1024, units: ["b", "Kib", "Mib", "Gib", "Tib", "Pib"] },
	bits_si: { base: 1000, units: ["b", "kb", "Mb", "Gb", "Tb", "Pb"] },
	bytes_per_second: {
		base: 1024,
		units: ["B", "KiB", "MiB", "GiB", "TiB", "PiB"],
		suffix: "/s",
	},
	bits_per_second: {
		base: 1000,
		units: ["b", "kb", "Mb", "Gb", "Tb", "Pb"],
		suffix: "/s",
	},
}

const numberFormats = new Map<string, Intl.NumberFormat>()

/** Intl.NumberFormat instances are costly to build, so one per locale and options is reused. */
function cachedNumberFormat(locale: string, options: Intl.NumberFormatOptions) {
	const key = `${locale}|${JSON.stringify(options)}`
	let format = numberFormats.get(key)
	if (!format) {
		format = new Intl.NumberFormat(locale, {
			signDisplay: "negative" as "auto", // not yet in the TypeScript lib types
			...options,
		})
		numberFormats.set(key, format)
	}
	return format
}

/** Fixed digits when `decimals` is set, otherwise up to `autoDigits` with trailing zeros dropped. */
function digitOptions(
	decimals: number | undefined,
	autoDigits: number
): Intl.NumberFormatOptions {
	return decimals === undefined
		? { minimumFractionDigits: 0, maximumFractionDigits: autoDigits }
		: { minimumFractionDigits: decimals, maximumFractionDigits: decimals }
}

function plainNumber(
	value: number,
	locale: string,
	decimals: number | undefined,
	autoDigits = 2
) {
	return cachedNumberFormat(locale, digitOptions(decimals, autoDigits)).format(
		value
	)
}

/** Rounds like the displayed text does, so a value that rounds to zero loses its minus sign. */
function signOf(
	value: number,
	decimals: number | undefined,
	autoDigits: number
) {
	const digits = decimals ?? autoDigits
	return value < 0 && Math.abs(value) >= 0.5 * 10 ** -digits ? "-" : ""
}

function formatScaled(
	value: number,
	scaled: ScaledUnits,
	locale: string,
	decimals: number | undefined
) {
	const autoDigits = scaled.base === 1000 && scaled.units[0] === "" ? 1 : 2
	const magnitude = Math.abs(value)
	let unitIndex = 0
	let scaledValue = magnitude
	while (unitIndex < scaled.units.length - 1 && scaledValue >= scaled.base) {
		scaledValue /= scaled.base
		unitIndex++
	}
	const digits = decimals ?? autoDigits
	const factor = 10 ** digits
	if (
		Math.round(scaledValue * factor) / factor >= scaled.base &&
		unitIndex < scaled.units.length - 1
	) {
		scaledValue /= scaled.base
		unitIndex++
	}
	const text = plainNumber(scaledValue, locale, decimals, autoDigits)
	const unit = `${scaled.units[unitIndex]}${scaled.suffix ?? ""}`
	const sign = signOf(value, decimals, autoDigits)
	const separator = scaled.units[0] === "" ? "" : " "
	return `${sign}${text}${unit === "" ? "" : separator + unit}`
}

const secondsPerUnit = [
	["d", 86_400],
	["h", 3_600],
	["m", 60],
	["s", 1],
] as const

const maxDurationParts = 3

function formatDuration(
	seconds: number,
	locale: string,
	decimals: number | undefined
) {
	const magnitude = Math.abs(seconds)
	const sign = signOf(seconds, decimals, 2)
	if (magnitude < 1) {
		return `${sign}${plainNumber(magnitude * 1000, locale, decimals)} ms`
	}
	if (magnitude < 60) {
		return `${sign}${plainNumber(magnitude, locale, decimals)} s`
	}
	let remaining = Math.round(magnitude)
	const parts: string[] = []
	for (const [unit, size] of secondsPerUnit) {
		const count = Math.floor(remaining / size)
		remaining -= count * size
		if (count > 0 && parts.length < maxDurationParts) {
			parts.push(`${plainNumber(count, locale, 0)}${unit}`)
		}
	}
	return `${sign}${parts.join(" ")}`
}

/**
 * Formats a number for display. `decimals` fixes the digits after the point;
 * left out, each format picks a sensible amount. Non-finite values show a dash.
 * Pass the same `locale` on server and client so markup matches on hydration.
 */
export function formatValue(
	value: number,
	id: FormatId,
	decimals: number | undefined,
	locale: string
): string {
	if (!Number.isFinite(value)) {
		return placeholder
	}
	switch (id) {
		case "none":
			return decimals === undefined ? String(value) : value.toFixed(decimals)
		case "number":
			return plainNumber(value, locale, decimals)
		case "percent":
			return `${plainNumber(value, locale, decimals)}%`
		case "percent_unit":
			return `${plainNumber(value * 100, locale, decimals)}%`
		case "milliseconds":
			return `${plainNumber(value, locale, decimals)} ms`
		case "seconds":
			return `${plainNumber(value, locale, decimals)} s`
		case "duration_ms":
			return formatDuration(value / 1000, locale, decimals)
		case "duration_s":
			return formatDuration(value, locale, decimals)
		case "currency_usd":
		case "currency_eur":
		case "currency_gbp":
			return cachedNumberFormat(locale, {
				style: "currency",
				currency: currencyCodes[id],
				...(decimals === undefined
					? {}
					: {
							minimumFractionDigits: decimals,
							maximumFractionDigits: decimals,
						}),
			}).format(value)
		case "datetime":
			return formatDateTime(value, locale)
		case "scientific":
			return cachedNumberFormat(locale, {
				notation: "scientific",
				minimumFractionDigits: decimals ?? 0,
				maximumFractionDigits: decimals ?? 2,
			}).format(value)
		default:
			return formatScaled(value, scaledFormats[id]!, locale, decimals)
	}
}
