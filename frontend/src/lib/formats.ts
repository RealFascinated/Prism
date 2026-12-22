import { formatDateTime } from "./format"

type UnitLadder = {
	symbols: readonly string[]
	/** Size of every unit in the ladder's smallest unit, same order as `symbols`. */
	sizes: readonly number[]
	suffix?: string
	/** Text between number and unit; "" glues them (1.2K). */
	joiner?: string
	autoDigits?: number
}

function geometricLadder(
	base: number,
	symbols: readonly string[],
	extra: Partial<UnitLadder> = {}
): UnitLadder {
	return {
		symbols,
		sizes: symbols.map((_, index) => base ** index),
		...extra,
	}
}

const ibytes = ["B", "KiB", "MiB", "GiB", "TiB", "PiB"]
const sibytes = ["B", "kB", "MB", "GB", "TB", "PB"]
const ibits = ["b", "Kib", "Mib", "Gib", "Tib", "Pib"]
const sibits = ["b", "kb", "Mb", "Gb", "Tb", "Pb"]

const compactSymbols = ["", "k", "M", "G", "T"]

/** A count with a fixed unit that grows k, M, G, T by 1000 (1.2k ms/s). */
function compactRate(suffix: string): UnitLadder {
	return geometricLadder(1000, compactSymbols, {
		suffix,
		joiner: "",
		autoDigits: 1,
	})
}

const ladders = {
	short: geometricLadder(1000, ["", "K", "M", "B", "T"], {
		joiner: "",
		autoDigits: 1,
	}),
	short_si: geometricLadder(1000, ["", "k", "M", "G", "T", "P"], {
		joiner: "",
		autoDigits: 1,
	}),
	bytes: geometricLadder(1024, ibytes),
	bytes_si: geometricLadder(1000, sibytes),
	bits: geometricLadder(1024, ibits),
	bits_si: geometricLadder(1000, sibits),
	bytes_rate: geometricLadder(1024, ibytes, { suffix: "/s" }),
	bytes_rate_si: geometricLadder(1000, sibytes, { suffix: "/s" }),
	bits_rate: geometricLadder(1024, ibits, { suffix: "/s" }),
	bits_rate_si: geometricLadder(1000, sibits, { suffix: "/s" }),
	hertz: geometricLadder(1000, ["Hz", "kHz", "MHz", "GHz", "THz"]),
	bytes_per_operation: geometricLadder(1024, ibytes, { suffix: "/op" }),
	bytes_per_event: geometricLadder(1024, ibytes, { suffix: "/event" }),
	bytes_per_request: geometricLadder(1024, ibytes, { suffix: "/req" }),
	bytes_per_minute: geometricLadder(1024, ibytes, { suffix: "/min" }),
	bytes_per_hour: geometricLadder(1024, ibytes, { suffix: "/h" }),
	bytes_per_day: geometricLadder(1024, ibytes, { suffix: "/d" }),
	nanoseconds_rate: compactRate(" ns/s"),
	microseconds_rate: compactRate(" µs/s"),
	milliseconds_rate: compactRate(" ms/s"),
	seconds_rate: compactRate(" s/s"),
	cpu: {
		symbols: ["mCPU", "CPU"],
		sizes: [1, 1000],
	},
	core_time: {
		symbols: ["core·s", "core·min", "core·h", "core·d"],
		sizes: [1, 60, 3600, 86_400],
	},
	time: {
		symbols: ["ns", "µs", "ms", "s", "min", "h", "d"],
		sizes: [1, 1e3, 1e6, 1e9, 6e10, 3.6e12, 8.64e13],
	},
} satisfies Record<string, UnitLadder>

type LadderId = keyof typeof ladders

/** A unit of a ladder: the format reads its input in `unit` and shows the best-fitting unit. */
type Scaled = { ladder: LadderId; unit: string }

/** `multiplier` is applied to the value before the number is shown. */
type Suffixed = { suffix: string; multiplier?: number }

type FormatDefinition = (
	| { kind: "plain" }
	| ({ kind: "scaled" } & Scaled)
	| ({ kind: "suffixed" } & Suffixed)
	| { kind: "currency"; code: string }
) & { label: string; group: string }

const scaled = (
	label: string,
	group: string,
	ladder: LadderId,
	unit: string
): FormatDefinition => ({ kind: "scaled", label, group, ladder, unit })

const suffixed = (
	label: string,
	group: string,
	suffix: string,
	multiplier?: number
): FormatDefinition => ({ kind: "suffixed", label, group, suffix, multiplier })

const plain = (label: string, group: string): FormatDefinition => ({
	kind: "plain",
	label,
	group,
})

const currency = (label: string, code: string): FormatDefinition => ({
	kind: "currency",
	label,
	group: "Currency",
	code,
})

/** Format ids in the order the editor lists them within their groups. */
export const formatIds = [
	"none",
	"number",
	"short",
	"scientific",
	"percent",
	"percent_unit",
	"nanoseconds",
	"microseconds",
	"milliseconds",
	"seconds",
	"minutes",
	"hours",
	"days",
	"duration_ms",
	"duration_s",
	"datetime",
	"bytes",
	"kibibytes",
	"mebibytes",
	"gibibytes",
	"tebibytes",
	"pebibytes",
	"bytes_si",
	"kilobytes",
	"megabytes",
	"gigabytes",
	"terabytes",
	"petabytes",
	"bits",
	"kibibits",
	"mebibits",
	"gibibits",
	"tebibits",
	"bits_si",
	"kilobits",
	"megabits",
	"gigabits",
	"terabits",
	"bytes_per_second",
	"kibibytes_per_second",
	"mebibytes_per_second",
	"gibibytes_per_second",
	"bytes_per_second_si",
	"kilobytes_per_second",
	"megabytes_per_second",
	"gigabytes_per_second",
	"bits_per_second_iec",
	"kibibits_per_second",
	"mebibits_per_second",
	"gibibits_per_second",
	"bits_per_second",
	"kilobits_per_second",
	"megabits_per_second",
	"gigabits_per_second",
	"hertz",
	"kilohertz",
	"megahertz",
	"gigahertz",
	"rpm",
	"requests_per_second",
	"requests_per_minute",
	"operations_per_second",
	"operations_per_minute",
	"celsius",
	"fahrenheit",
	"kelvin",
	"currency_usd",
	"currency_eur",
	"currency_gbp",
	"currency_jpy",
	"currency_cad",
	"currency_aud",
	"currency_chf",
	"currency_cny",
	"currency_inr",
	"nanoseconds_per_second",
	"microseconds_per_second",
	"milliseconds_per_second",
	"seconds_per_second",
	"cpu_cores",
	"cpu_millicores",
	"cpu_cores_from_ms_per_second",
	"core_seconds",
	"events_per_second",
	"events_per_minute",
	"events_per_hour",
	"events_per_day",
	"requests_per_hour",
	"requests_per_day",
	"operations_per_hour",
	"operations_per_day",
	"per_second",
	"per_minute",
	"per_hour",
	"per_day",
	"bytes_per_operation",
	"bytes_per_event",
	"bytes_per_request",
	"ratio",
	"short_si",
	"datetime_s",
	"percentage_points",
	"rows_per_second",
	"messages_per_second",
	"packets_per_second",
	"transactions_per_second",
	"bytes_per_minute",
	"bytes_per_hour",
	"bytes_per_day",
] as const

export type FormatId = (typeof formatIds)[number]

export const maxDecimals = 10

const formatDefinitions: Record<FormatId, FormatDefinition> = {
	none: plain("None", "Misc"),
	number: plain("Number", "Misc"),
	short: scaled("Short (1.2K)", "Misc", "short", ""),
	scientific: plain("Scientific", "Misc"),
	percent: suffixed("Percent (0-100)", "Percent", "%"),
	percent_unit: suffixed("Percent (0.0-1.0)", "Percent", "%", 100),
	nanoseconds: scaled("Nanoseconds (ns)", "Time", "time", "ns"),
	microseconds: scaled("Microseconds (µs)", "Time", "time", "µs"),
	milliseconds: scaled("Milliseconds (ms)", "Time", "time", "ms"),
	seconds: scaled("Seconds (s)", "Time", "time", "s"),
	minutes: scaled("Minutes (min)", "Time", "time", "min"),
	hours: scaled("Hours (h)", "Time", "time", "h"),
	days: scaled("Days (d)", "Time", "time", "d"),
	duration_ms: plain("Duration (from ms)", "Time"),
	duration_s: plain("Duration (from s)", "Time"),
	datetime: plain("Date and time (from ms)", "Time"),
	bytes: scaled("Bytes (IEC)", "Data", "bytes", "B"),
	kibibytes: scaled("Kibibytes (KiB)", "Data", "bytes", "KiB"),
	mebibytes: scaled("Mebibytes (MiB)", "Data", "bytes", "MiB"),
	gibibytes: scaled("Gibibytes (GiB)", "Data", "bytes", "GiB"),
	tebibytes: scaled("Tebibytes (TiB)", "Data", "bytes", "TiB"),
	pebibytes: scaled("Pebibytes (PiB)", "Data", "bytes", "PiB"),
	bytes_si: scaled("Bytes (SI)", "Data", "bytes_si", "B"),
	kilobytes: scaled("Kilobytes (kB)", "Data", "bytes_si", "kB"),
	megabytes: scaled("Megabytes (MB)", "Data", "bytes_si", "MB"),
	gigabytes: scaled("Gigabytes (GB)", "Data", "bytes_si", "GB"),
	terabytes: scaled("Terabytes (TB)", "Data", "bytes_si", "TB"),
	petabytes: scaled("Petabytes (PB)", "Data", "bytes_si", "PB"),
	bits: scaled("Bits (IEC)", "Data", "bits", "b"),
	kibibits: scaled("Kibibits (Kib)", "Data", "bits", "Kib"),
	mebibits: scaled("Mebibits (Mib)", "Data", "bits", "Mib"),
	gibibits: scaled("Gibibits (Gib)", "Data", "bits", "Gib"),
	tebibits: scaled("Tebibits (Tib)", "Data", "bits", "Tib"),
	bits_si: scaled("Bits (SI)", "Data", "bits_si", "b"),
	kilobits: scaled("Kilobits (kb)", "Data", "bits_si", "kb"),
	megabits: scaled("Megabits (Mb)", "Data", "bits_si", "Mb"),
	gigabits: scaled("Gigabits (Gb)", "Data", "bits_si", "Gb"),
	terabits: scaled("Terabits (Tb)", "Data", "bits_si", "Tb"),
	bytes_per_second: scaled("Bytes/sec (IEC)", "Data rate", "bytes_rate", "B"),
	kibibytes_per_second: scaled(
		"Kibibytes/sec",
		"Data rate",
		"bytes_rate",
		"KiB"
	),
	mebibytes_per_second: scaled(
		"Mebibytes/sec",
		"Data rate",
		"bytes_rate",
		"MiB"
	),
	gibibytes_per_second: scaled(
		"Gibibytes/sec",
		"Data rate",
		"bytes_rate",
		"GiB"
	),
	bytes_per_second_si: scaled(
		"Bytes/sec (SI)",
		"Data rate",
		"bytes_rate_si",
		"B"
	),
	kilobytes_per_second: scaled(
		"Kilobytes/sec",
		"Data rate",
		"bytes_rate_si",
		"kB"
	),
	megabytes_per_second: scaled(
		"Megabytes/sec",
		"Data rate",
		"bytes_rate_si",
		"MB"
	),
	gigabytes_per_second: scaled(
		"Gigabytes/sec",
		"Data rate",
		"bytes_rate_si",
		"GB"
	),
	bits_per_second_iec: scaled("Bits/sec (IEC)", "Data rate", "bits_rate", "b"),
	kibibits_per_second: scaled("Kibibits/sec", "Data rate", "bits_rate", "Kib"),
	mebibits_per_second: scaled("Mebibits/sec", "Data rate", "bits_rate", "Mib"),
	gibibits_per_second: scaled("Gibibits/sec", "Data rate", "bits_rate", "Gib"),
	bits_per_second: scaled("Bits/sec (SI)", "Data rate", "bits_rate_si", "b"),
	kilobits_per_second: scaled(
		"Kilobits/sec",
		"Data rate",
		"bits_rate_si",
		"kb"
	),
	megabits_per_second: scaled(
		"Megabits/sec",
		"Data rate",
		"bits_rate_si",
		"Mb"
	),
	gigabits_per_second: scaled(
		"Gigabits/sec",
		"Data rate",
		"bits_rate_si",
		"Gb"
	),
	hertz: scaled("Hertz (Hz)", "Frequency", "hertz", "Hz"),
	kilohertz: scaled("Kilohertz (kHz)", "Frequency", "hertz", "kHz"),
	megahertz: scaled("Megahertz (MHz)", "Frequency", "hertz", "MHz"),
	gigahertz: scaled("Gigahertz (GHz)", "Frequency", "hertz", "GHz"),
	rpm: suffixed("Revolutions per minute (rpm)", "Frequency", " rpm"),
	requests_per_second: suffixed("Requests/sec (req/s)", "Throughput", " req/s"),
	requests_per_minute: suffixed(
		"Requests/min (req/min)",
		"Throughput",
		" req/min"
	),
	operations_per_second: suffixed(
		"Operations/sec (ops/s)",
		"Throughput",
		" ops/s"
	),
	operations_per_minute: suffixed(
		"Operations/min (ops/min)",
		"Throughput",
		" ops/min"
	),
	celsius: suffixed("Celsius (°C)", "Temperature", " °C"),
	fahrenheit: suffixed("Fahrenheit (°F)", "Temperature", " °F"),
	kelvin: suffixed("Kelvin (K)", "Temperature", " K"),
	currency_usd: currency("US dollars ($)", "USD"),
	currency_eur: currency("Euros (€)", "EUR"),
	currency_gbp: currency("Pounds (£)", "GBP"),
	currency_jpy: currency("Yen (¥)", "JPY"),
	currency_cad: currency("Canadian dollars (C$)", "CAD"),
	currency_aud: currency("Australian dollars (A$)", "AUD"),
	currency_chf: currency("Swiss francs (CHF)", "CHF"),
	currency_cny: currency("Yuan (CN¥)", "CNY"),
	currency_inr: currency("Rupees (₹)", "INR"),
	nanoseconds_per_second: scaled(
		"Nanoseconds/sec (ns/s)",
		"Time",
		"nanoseconds_rate",
		""
	),
	microseconds_per_second: scaled(
		"Microseconds/sec (µs/s)",
		"Time",
		"microseconds_rate",
		""
	),
	milliseconds_per_second: scaled(
		"Milliseconds/sec (ms/s)",
		"Time",
		"milliseconds_rate",
		""
	),
	seconds_per_second: scaled("Seconds/sec (s/s)", "Time", "seconds_rate", ""),
	cpu_cores: scaled("CPU cores", "CPU", "cpu", "CPU"),
	cpu_millicores: scaled("CPU millicores", "CPU", "cpu", "mCPU"),
	cpu_cores_from_ms_per_second: suffixed(
		"CPU cores (from ms/s)",
		"CPU",
		" CPU",
		1 / 1000
	),
	core_seconds: scaled("Core-seconds", "CPU", "core_time", "core·s"),
	events_per_second: suffixed("Events/sec (evt/s)", "Throughput", " evt/s"),
	events_per_minute: suffixed("Events/min (evt/min)", "Throughput", " evt/min"),
	events_per_hour: suffixed("Events/hour (evt/h)", "Throughput", " evt/h"),
	events_per_day: suffixed("Events/day (evt/d)", "Throughput", " evt/d"),
	requests_per_hour: suffixed("Requests/hour (req/h)", "Throughput", " req/h"),
	requests_per_day: suffixed("Requests/day (req/d)", "Throughput", " req/d"),
	operations_per_hour: suffixed(
		"Operations/hour (ops/h)",
		"Throughput",
		" ops/h"
	),
	operations_per_day: suffixed(
		"Operations/day (ops/d)",
		"Throughput",
		" ops/d"
	),
	per_second: suffixed("Per second (/s)", "Throughput", "/s"),
	per_minute: suffixed("Per minute (/min)", "Throughput", "/min"),
	per_hour: suffixed("Per hour (/h)", "Throughput", "/h"),
	per_day: suffixed("Per day (/d)", "Throughput", "/d"),
	bytes_per_operation: scaled(
		"Bytes/operation",
		"Data",
		"bytes_per_operation",
		"B"
	),
	bytes_per_event: scaled("Bytes/event", "Data", "bytes_per_event", "B"),
	bytes_per_request: scaled("Bytes/request", "Data", "bytes_per_request", "B"),
	ratio: suffixed("Ratio (×)", "Misc", "×"),
	short_si: scaled("Short SI (1.2k)", "Misc", "short_si", ""),
	datetime_s: plain("Date and time (from s)", "Time"),
	percentage_points: suffixed("Percentage points (pp)", "Percent", " pp"),
	rows_per_second: suffixed("Rows/sec (rows/s)", "Throughput", " rows/s"),
	messages_per_second: suffixed("Messages/sec (msg/s)", "Throughput", " msg/s"),
	packets_per_second: suffixed("Packets/sec (pkt/s)", "Throughput", " pkt/s"),
	transactions_per_second: suffixed(
		"Transactions/sec (txn/s)",
		"Throughput",
		" txn/s"
	),
	bytes_per_minute: scaled("Bytes/min", "Data rate", "bytes_per_minute", "B"),
	bytes_per_hour: scaled("Bytes/hour", "Data rate", "bytes_per_hour", "B"),
	bytes_per_day: scaled("Bytes/day", "Data rate", "bytes_per_day", "B"),
}

export const formatLabels = Object.fromEntries(
	formatIds.map((id) => [id, formatDefinitions[id].label])
) as Record<FormatId, string>

/** Format ids in the order and groups the editor lists them. */
export const formatGroups: { label: string; formats: FormatId[] }[] = []
for (const id of formatIds) {
	const label = formatDefinitions[id].group
	let group = formatGroups.find((candidate) => candidate.label === label)
	if (!group) {
		group = { label, formats: [] }
		formatGroups.push(group)
	}
	group.formats.push(id)
}

const placeholder = "–"

const epochMilliseconds = 1_767_618_249_000

/** A value that shows what a format looks like: a recent timestamp for dates, 1234.5678 otherwise. */
export function sampleValue(id: FormatId): number {
	switch (id) {
		case "datetime":
			return epochMilliseconds
		case "datetime_s":
			return epochMilliseconds / 1000
		default:
			return 1234.5678
	}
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

/**
 * Digits after the point for a value shown without explicit `decimals`:
 * three significant digits below 1 (0.0167), two decimals up to 100, one up to
 * 1000 and none beyond, so float noise like 18.433333333333334 never shows.
 */
export function autoDecimals(value: number): number {
	const magnitude = Math.abs(value)
	if (magnitude === 0 || !Number.isFinite(magnitude)) {
		return 0
	}
	if (magnitude >= 1000) {
		return 0
	}
	if (magnitude >= 100) {
		return 1
	}
	if (magnitude >= 1) {
		return 2
	}
	return Math.min(maxDecimals, Math.floor(-Math.log10(magnitude)) + 3)
}

/** Fixed digits, or up to `digits` with trailing zeros dropped when `trim` is set. */
function digitOptions(digits: number, trim: boolean): Intl.NumberFormatOptions {
	return {
		minimumFractionDigits: trim ? 0 : digits,
		maximumFractionDigits: digits,
	}
}

/** Fixed digits when `decimals` is set, otherwise the automatic amount with trailing zeros dropped. */
function plainNumber(
	value: number,
	locale: string,
	decimals: number | undefined,
	extra: Intl.NumberFormatOptions = {}
) {
	return cachedNumberFormat(locale, {
		...digitOptions(decimals ?? autoDecimals(value), decimals === undefined),
		...extra,
	}).format(value)
}

/** Rounds like the displayed text does, so a value that rounds to zero loses its minus sign. */
function signOf(value: number, digits: number) {
	return value < 0 && Math.abs(value) >= 0.5 * 10 ** -digits ? "-" : ""
}

function formatScaled(
	value: number,
	{ ladder: ladderId, unit }: Scaled,
	locale: string,
	decimals: number | undefined
) {
	const ladder: UnitLadder = ladders[ladderId]
	const inputIndex = ladder.symbols.indexOf(unit)
	const magnitude = Math.abs(value) * ladder.sizes[inputIndex]
	let unitIndex = magnitude === 0 ? inputIndex : 0
	while (
		magnitude !== 0 &&
		unitIndex < ladder.sizes.length - 1 &&
		magnitude >= ladder.sizes[unitIndex + 1]
	) {
		unitIndex++
	}
	const digitsFor = (shown: number) => {
		if (decimals !== undefined) {
			return decimals
		}
		const automatic = autoDecimals(shown)
		return ladder.autoDigits !== undefined && shown >= 1
			? Math.min(automatic, ladder.autoDigits)
			: automatic
	}
	const factor = 10 ** digitsFor(magnitude / ladder.sizes[unitIndex])
	const rounded =
		Math.round((magnitude / ladder.sizes[unitIndex]) * factor) / factor
	if (
		unitIndex < ladder.sizes.length - 1 &&
		rounded * ladder.sizes[unitIndex] >= ladder.sizes[unitIndex + 1]
	) {
		unitIndex++
	}
	const scaledValue = magnitude / ladder.sizes[unitIndex]
	const digits = digitsFor(scaledValue)
	const text = cachedNumberFormat(
		locale,
		digitOptions(digits, decimals === undefined)
	).format(scaledValue)
	const symbol = `${ladder.symbols[unitIndex]}${ladder.suffix ?? ""}`
	const sign = signOf(value < 0 ? -scaledValue : scaledValue, digits)
	return `${sign}${text}${symbol === "" ? "" : (ladder.joiner ?? " ") + symbol}`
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
	const direction = seconds < 0 ? -1 : 1
	if (magnitude < 1) {
		const millis = magnitude * 1000
		const sign = signOf(direction * millis, decimals ?? autoDecimals(millis))
		return `${sign}${plainNumber(millis, locale, decimals)} ms`
	}
	if (magnitude < 60) {
		const sign = signOf(seconds, decimals ?? autoDecimals(magnitude))
		return `${sign}${plainNumber(magnitude, locale, decimals)} s`
	}
	const sign = signOf(seconds, 0)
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

/** Keeps `decimals` a whole number the number formatter accepts; anything unusable means automatic. */
function clampDecimals(decimals: number | undefined) {
	if (decimals === undefined || !Number.isFinite(decimals)) {
		return undefined
	}
	return Math.min(maxDecimals, Math.max(0, Math.round(decimals)))
}

/**
 * Formats a number for display. `decimals` fixes the digits after the point;
 * left out, each format picks a sensible amount. Non-finite values show a dash.
 * Pass the same `locale` on server and client so markup matches on hydration.
 */
export function formatValue(
	value: number,
	id: FormatId,
	requestedDecimals: number | undefined,
	locale: string
): string {
	if (!Number.isFinite(value)) {
		return placeholder
	}
	const decimals = clampDecimals(requestedDecimals)
	const definition = formatDefinitions[id]
	switch (definition.kind) {
		case "scaled":
			return formatScaled(value, definition, locale, decimals)
		case "suffixed":
			return `${plainNumber(
				value * (definition.multiplier ?? 1),
				locale,
				decimals
			)}${definition.suffix}`
		case "currency":
			return cachedNumberFormat(locale, {
				style: "currency",
				currency: definition.code,
				...(decimals === undefined
					? {}
					: {
							minimumFractionDigits: decimals,
							maximumFractionDigits: decimals,
						}),
			}).format(value)
		case "plain":
			return formatPlain(value, id, decimals, locale)
	}
}

/** Epoch milliseconds as a UTC date and time; a value outside the range dates can hold shows a dash. */
function formatEpoch(milliseconds: number, locale: string) {
	return Number.isNaN(new Date(milliseconds).getTime())
		? placeholder
		: formatDateTime(milliseconds, locale)
}

function formatPlain(
	value: number,
	id: FormatId,
	decimals: number | undefined,
	locale: string
) {
	switch (id) {
		case "none":
			return plainNumber(value, locale, decimals, { useGrouping: false })
		case "duration_ms":
			return formatDuration(value / 1000, locale, decimals)
		case "duration_s":
			return formatDuration(value, locale, decimals)
		case "datetime":
			return formatEpoch(value, locale)
		case "datetime_s":
			return formatEpoch(value * 1000, locale)
		case "scientific":
			return cachedNumberFormat(locale, {
				notation: "scientific",
				minimumFractionDigits: decimals ?? 0,
				maximumFractionDigits: decimals ?? 2,
			}).format(value)
		default:
			return plainNumber(value, locale, decimals)
	}
}

export function usesBinaryByteUnits(id: FormatId): boolean {
	const definition = formatDefinitions[id]
	return (
		definition.kind === "scaled" &&
		(definition.ladder === "bytes" ||
			definition.ladder === "bytes_rate" ||
			definition.ladder.startsWith("bytes_per_"))
	)
}

export function formatAxisValue(
	value: number,
	id: FormatId,
	decimals: number | undefined,
	locale: string
): string {
	if (
		value === 0 &&
		(id === "duration_ms" ||
			id === "duration_s" ||
			formatDefinitions[id].group === "Time")
	) {
		return formatValue(value, "number", 0, locale)
	}
	return formatValue(value, id, decimals, locale)
}
