import { describe, expect, test } from "bun:test"
import {
	type FormatId,
	autoDecimals,
	formatGroups,
	formatIds,
	formatLabels,
	formatValue,
	sampleValue,
} from "./formats"

const en = "en-US"
const format = (value: number, id: FormatId, decimals?: number, locale = en) =>
	formatValue(value, id, decimals, locale)

describe("format list", () => {
	test("every id has a label and exactly one group", () => {
		const grouped = formatGroups.flatMap((group) => group.formats)
		expect([...grouped].sort()).toEqual([...formatIds].sort())
		for (const id of formatIds) {
			expect(formatLabels[id]).toBeTruthy()
		}
	})
})

describe("picker groups", () => {
	const groupOf = (id: FormatId) =>
		formatGroups.find((group) => group.formats.includes(id))?.label

	test("new formats land in sensible groups with unique labels", () => {
		expect(groupOf("cpu_cores")).toBe("CPU")
		expect(groupOf("core_seconds")).toBe("CPU")
		expect(groupOf("nanoseconds_per_second")).toBe("Time")
		expect(groupOf("datetime_s")).toBe("Time")
		expect(groupOf("events_per_day")).toBe("Throughput")
		expect(groupOf("bytes_per_event")).toBe("Data")
		expect(groupOf("bytes_per_day")).toBe("Data rate")
		expect(groupOf("percentage_points")).toBe("Percent")
		expect(groupOf("ratio")).toBe("Misc")
		const labels = formatIds.map((id) => formatLabels[id])
		expect(new Set(labels).size).toBe(labels.length)
	})
})

describe("automatic decimals", () => {
	test("float noise never shows", () => {
		expect(format(18 + 13 / 30, "number")).toBe("18.43")
		expect(format(1 / 60, "number")).toBe("0.0167")
		expect(format(0.1 + 0.2, "number")).toBe("0.3")
		expect(format(2 / 3, "number")).toBe("0.667")
	})

	test("fewer decimals as values grow", () => {
		expect(autoDecimals(0.5)).toBe(3)
		expect(autoDecimals(5.55555)).toBe(2)
		expect(autoDecimals(123.456)).toBe(1)
		expect(autoDecimals(12345.678)).toBe(0)
		expect(autoDecimals(-12345.678)).toBe(0)
	})

	test("tiny values keep their significant digits, capped", () => {
		expect(autoDecimals(0.000123)).toBe(6)
		expect(autoDecimals(1e-30)).toBe(10)
		expect(autoDecimals(0)).toBe(0)
	})

	test("every format rounds", () => {
		expect(format(18 + 13 / 30, "percent")).toBe("18.43%")
		expect(format((18 + 13 / 30) / 100, "percent_unit")).toBe("18.43%")
		expect(format(1.2345678, "currency_usd")).toBe("$1.23")
		expect(format(1234.5678, "bytes")).toBe("1.21 KiB")
		expect(format(2.3333333333, "seconds")).toBe("2.33 s")
		expect(format(1 / 60, "duration_s")).toBe("16.67 ms")
		expect(format(1.5555555, "requests_per_second")).toBe("1.56 req/s")
		expect(format(1 / 60, "short")).toBe("0.0167")
	})

	test("explicit decimals still win", () => {
		expect(format(18 + 13 / 30, "number", 3)).toBe("18.433")
		expect(format(1 / 60, "number", 0)).toBe("0")
	})
})

describe("edge values", () => {
	test("non-finite values show a dash in every format", () => {
		for (const id of formatIds) {
			expect(format(Number.NaN, id)).toBe("–")
			expect(format(Number.POSITIVE_INFINITY, id)).toBe("–")
		}
	})

	test("milliseconds per second stay in ms/s and scale to k", () => {
		expect(format(850, "milliseconds_per_second")).toBe("850 ms/s")
		expect(format(1234, "milliseconds_per_second")).toBe("1.2k ms/s")
		expect(format(0, "milliseconds_per_second")).toBe("0 ms/s")
		expect(format(12.5, "milliseconds_per_second", 1)).toBe("12.5 ms/s")
	})

	test("zero", () => {
		expect(format(0, "number")).toBe("0")
		expect(format(0, "short")).toBe("0")
		expect(format(0, "bytes")).toBe("0 B")
		expect(format(0, "duration_ms")).toBe("0 ms")
		expect(format(0, "percent")).toBe("0%")
		expect(format(0, "currency_usd")).toBe("$0.00")
	})

	test("negative values keep the sign, values that round to zero lose it", () => {
		expect(format(-1234.5, "number")).toBe("-1,235")
		expect(format(-1500, "short")).toBe("-1.5K")
		expect(format(-2048, "bytes")).toBe("-2 KiB")
		expect(format(-0.001, "number")).toBe("-0.001")
		expect(format(-0.001, "number", 1)).toBe("0.0")
	})
})

describe("none and number", () => {
	test("none has no separators", () => {
		expect(format(1234.5678, "none")).toBe("1235")
		expect(format(18 + 13 / 30, "none")).toBe("18.43")
		expect(format(1234.5678, "none", 1)).toBe("1234.6")
	})

	test("number groups by locale", () => {
		expect(format(1234567.891, "number")).toBe("1,234,568")
		expect(format(1234567.891, "number", 2)).toBe("1,234,567.89")
		expect(format(1234567.891, "number", 0)).toBe("1,234,568")
		expect(format(5, "number", 2)).toBe("5.00")
		expect(format(1234567.5, "number", 1, "de-DE")).toBe("1.234.567,5")
	})
})

describe("short", () => {
	test("scales by thousands", () => {
		expect(format(999, "short")).toBe("999")
		expect(format(1234, "short")).toBe("1.2K")
		expect(format(3_400_000, "short")).toBe("3.4M")
		expect(format(1_100_000_000, "short")).toBe("1.1B")
		expect(format(2_000_000_000_000, "short")).toBe("2T")
		expect(format(1234, "short", 2)).toBe("1.23K")
	})

	test("rounding up crosses into the next unit", () => {
		expect(format(999_999, "short")).toBe("1M")
	})

	test("huge values stay on the largest unit", () => {
		expect(format(5e18, "short")).toBe("5,000,000T")
	})
})

describe("percent", () => {
	test("percent shows the value as is", () => {
		expect(format(45.234, "percent")).toBe("45.23%")
		expect(format(45.234, "percent", 0)).toBe("45%")
	})

	test("percent_unit multiplies by 100", () => {
		expect(format(0.4523, "percent_unit")).toBe("45.23%")
		expect(format(1, "percent_unit", 0)).toBe("100%")
	})
})

describe("data sizes", () => {
	test("IEC bytes use 1024", () => {
		expect(format(1023, "bytes")).toBe("1,023 B")
		expect(format(1024, "bytes")).toBe("1 KiB")
		expect(format(1536, "bytes")).toBe("1.5 KiB")
		expect(format(5 * 1024 ** 3, "bytes", 1)).toBe("5.0 GiB")
	})

	test("SI bytes use 1000", () => {
		expect(format(1000, "bytes_si")).toBe("1 kB")
		expect(format(2_500_000, "bytes_si")).toBe("2.5 MB")
	})

	test("bits", () => {
		expect(format(2048, "bits")).toBe("2 Kib")
		expect(format(3000, "bits_si")).toBe("3 kb")
	})

	test("rounding up crosses into the next unit", () => {
		expect(format(1024 * 1024 - 1, "bytes")).toBe("1 MiB")
	})

	test("rates add /s", () => {
		expect(format(1024 * 1024, "bytes_per_second")).toBe("1 MiB/s")
		expect(format(8_000_000, "bits_per_second")).toBe("8 Mb/s")
	})

	test("beyond the largest unit stays there", () => {
		expect(format(2 * 1024 ** 6, "bytes")).toBe("2,048 PiB")
	})
})

describe("durations", () => {
	test("sub-second values show milliseconds", () => {
		expect(format(120, "duration_ms")).toBe("120 ms")
		expect(format(0.5, "duration_s")).toBe("500 ms")
	})

	test("under a minute shows seconds", () => {
		expect(format(1500, "duration_ms")).toBe("1.5 s")
		expect(format(12.345, "duration_s", 1)).toBe("12.3 s")
	})

	test("longer values break into units", () => {
		expect(format(3723, "duration_s")).toBe("1h 2m 3s")
		expect(format(3_723_000, "duration_ms")).toBe("1h 2m 3s")
		expect(format(3600, "duration_s")).toBe("1h")
		expect(format(90_061, "duration_s")).toBe("1d 1h 1m")
		expect(format(-120, "duration_s")).toBe("-2m")
	})

	test("rounds to whole seconds from a minute up", () => {
		expect(format(59.6, "duration_s", 0)).toBe("60 s")
		expect(format(119.6, "duration_s")).toBe("2m")
	})

	test("time units scale to the best-fitting unit", () => {
		expect(format(90_000, "milliseconds")).toBe("1.5 min")
		expect(format(1234.5, "milliseconds")).toBe("1.23 s")
		expect(format(3, "seconds", 1)).toBe("3.0 s")
		expect(format(0.5, "seconds")).toBe("500 ms")
		expect(format(1500, "nanoseconds")).toBe("1.5 µs")
		expect(format(2500, "microseconds")).toBe("2.5 ms")
		expect(format(90, "minutes")).toBe("1.5 h")
		expect(format(36, "hours")).toBe("1.5 d")
		expect(format(400, "days")).toBe("400 d")
	})

	test("time edge cases", () => {
		expect(format(0, "milliseconds")).toBe("0 ms")
		expect(format(0, "days")).toBe("0 d")
		expect(format(-90_000, "milliseconds")).toBe("-1.5 min")
		expect(format(59_999, "milliseconds")).toBe("1 min")
		expect(format(0.4, "nanoseconds")).toBe("0.4 ns")
		expect(format(-0.001, "nanoseconds", 0)).toBe("0 ns")
		expect(format(1e12, "days")).toBe("1,000,000,000,000 d")
	})
})

describe("data units by input unit", () => {
	test("each id reads its own unit and scales both ways", () => {
		expect(format(1500, "megabytes")).toBe("1.5 GB")
		expect(format(0.5, "megabytes")).toBe("500 kB")
		expect(format(1536, "mebibytes")).toBe("1.5 GiB")
		expect(format(1, "kibibytes")).toBe("1 KiB")
		expect(format(0.5, "kibibytes")).toBe("512 B")
		expect(format(2, "petabytes")).toBe("2 PB")
		expect(format(1000, "kilobits")).toBe("1 Mb")
		expect(format(1024, "kibibits")).toBe("1 Mib")
		expect(format(1, "tebibytes")).toBe("1 TiB")
	})

	test("edge cases", () => {
		expect(format(0, "megabytes")).toBe("0 MB")
		expect(format(-1500, "megabytes")).toBe("-1.5 GB")
		expect(format(1023.999, "bytes")).toBe("1 KiB")
		expect(format(1023.99, "bytes")).toBe("1 KiB")
		expect(format(1000.4, "bytes")).toBe("1,000 B")
		expect(format(1023.99, "bytes", 0)).toBe("1 KiB")
		expect(format(999.999, "bytes_si")).toBe("1 kB")
		expect(format(1e30, "bytes")).toContain("PiB")
		expect(format(-0.001, "megabytes", 0)).toBe("-1 kB")
	})

	test("rates", () => {
		expect(format(1500, "megabytes_per_second")).toBe("1.5 GB/s")
		expect(format(1, "mebibytes_per_second")).toBe("1 MiB/s")
		expect(format(1000, "bytes_per_second_si")).toBe("1 kB/s")
		expect(format(100, "megabits_per_second")).toBe("100 Mb/s")
		expect(format(1024, "bits_per_second_iec")).toBe("1 Kib/s")
		expect(format(1, "gigabits_per_second")).toBe("1 Gb/s")
	})
})

describe("frequency, throughput and temperature", () => {
	test("hertz scales", () => {
		expect(format(2500, "hertz")).toBe("2.5 kHz")
		expect(format(3.2, "gigahertz")).toBe("3.2 GHz")
		expect(format(1500, "megahertz")).toBe("1.5 GHz")
		expect(format(0, "hertz")).toBe("0 Hz")
	})

	test("plain suffixes", () => {
		expect(format(1200, "rpm")).toBe("1,200 rpm")
		expect(format(12.5, "requests_per_second")).toBe("12.5 req/s")
		expect(format(3, "operations_per_minute", 1)).toBe("3.0 ops/min")
		expect(format(-0.001, "requests_per_second")).toBe("-0.001 req/s")
	})

	test("temperature", () => {
		expect(format(21.456, "celsius")).toBe("21.46 °C")
		expect(format(-40, "fahrenheit")).toBe("-40 °F")
		expect(format(0, "kelvin")).toBe("0 K")
	})
})

describe("currency", () => {
	test("uses the locale and the currency's own digits", () => {
		expect(format(1234.5, "currency_usd")).toBe("$1,234.50")
		expect(format(1234.5, "currency_gbp")).toBe("£1,234.50")
		expect(format(1234.5, "currency_eur", undefined, "de-DE")).toBe(
			"1.234,50\u00a0€"
		)
		expect(format(1234.567, "currency_usd", 0)).toBe("$1,235")
		expect(format(1234.5, "currency_jpy")).toBe("¥1,235")
		expect(format(-5, "currency_cad")).toBe("-CA$5.00")
		expect(format(0, "currency_inr")).toBe("₹0.00")
	})
})

describe("scientific", () => {
	test("uses exponent notation", () => {
		expect(format(12345, "scientific")).toBe("1.23E4")
		expect(format(0.00012, "scientific", 1)).toBe("1.2E-4")
		expect(format(0, "scientific")).toBe("0E0")
	})
})

describe("datetime", () => {
	test("shows epoch milliseconds as a UTC date and time", () => {
		expect(format(Date.UTC(2026, 0, 5, 13, 4, 9), "datetime")).toContain(
			"Jan 5, 2026"
		)
		expect(format(Date.UTC(2026, 0, 5, 13, 4, 9), "datetime")).toEndWith("UTC")
	})
})

describe("v18 formats", () => {
	const cases: [FormatId, number, string][] = [
		["nanoseconds_per_second", 20_000, "20k ns/s"],
		["microseconds_per_second", 500, "500 µs/s"],
		["milliseconds_per_second", 850, "850 ms/s"],
		["seconds_per_second", 0.75, "0.75 s/s"],
		["cpu_cores", 0.25, "250 mCPU"],
		["cpu_cores", 1.5, "1.5 CPU"],
		["cpu_millicores", 1500, "1.5 CPU"],
		["cpu_millicores", 250, "250 mCPU"],
		["cpu_cores_from_ms_per_second", 1000, "1 CPU"],
		["cpu_cores_from_ms_per_second", 2500, "2.5 CPU"],
		["core_seconds", 5400, "1.5 core·h"],
		["core_seconds", 30, "30 core·s"],
		["core_seconds", 90, "1.5 core·min"],
		["core_seconds", 172_800, "2 core·d"],
		["events_per_second", 12, "12 evt/s"],
		["events_per_minute", 25, "25 evt/min"],
		["events_per_hour", 120, "120 evt/h"],
		["events_per_day", 500, "500 evt/d"],
		["requests_per_hour", 12, "12 req/h"],
		["requests_per_day", 80, "80 req/d"],
		["operations_per_hour", 4, "4 ops/h"],
		["operations_per_day", 50, "50 ops/d"],
		["per_second", 12, "12/s"],
		["per_minute", 5, "5/min"],
		["per_hour", 3, "3/h"],
		["per_day", 9, "9/d"],
		["bytes_per_operation", 1536, "1.5 KiB/op"],
		["bytes_per_event", 1536, "1.5 KiB/event"],
		["bytes_per_request", 1536, "1.5 KiB/req"],
		["ratio", 3.25, "3.25×"],
		["short_si", 1500, "1.5k"],
		["short_si", 2_500_000_000_000_000, "2.5P"],
		["percentage_points", -2.5, "-2.5 pp"],
		["rows_per_second", 100, "100 rows/s"],
		["messages_per_second", 25, "25 msg/s"],
		["packets_per_second", 20, "20 pkt/s"],
		["transactions_per_second", 4, "4 txn/s"],
		["bytes_per_minute", 1_048_576, "1 MiB/min"],
		["bytes_per_hour", 1_048_576, "1 MiB/h"],
		["bytes_per_day", 1_048_576, "1 MiB/d"],
	]

	test("scales and suffixes", () => {
		for (const [id, value, expected] of cases) {
			expect(format(value, id)).toBe(expected)
		}
	})

	test("compact rates keep their unit and grow by 1000", () => {
		expect(format(1234, "milliseconds_per_second")).toBe("1.2k ms/s")
		expect(format(3_000_000_000, "nanoseconds_per_second")).toBe("3G ns/s")
		expect(format(999.99, "microseconds_per_second", 0)).toBe("1k µs/s")
	})

	test("zero keeps the input unit", () => {
		expect(format(0, "cpu_cores")).toBe("0 CPU")
		expect(format(0, "cpu_millicores")).toBe("0 mCPU")
		expect(format(0, "cpu_cores_from_ms_per_second")).toBe("0 CPU")
		expect(format(0, "core_seconds")).toBe("0 core·s")
		expect(format(0, "bytes_per_event")).toBe("0 B/event")
		expect(format(0, "seconds_per_second")).toBe("0 s/s")
		expect(format(0, "ratio")).toBe("0×")
		expect(format(0, "short_si")).toBe("0")
		expect(format(0, "per_second")).toBe("0/s")
	})

	test("negative values keep the sign", () => {
		expect(format(-1500, "cpu_millicores")).toBe("-1.5 CPU")
		expect(format(-2048, "bytes_per_request")).toBe("-2 KiB/req")
		expect(format(-1500, "short_si")).toBe("-1.5k")
		expect(format(-3.25, "ratio")).toBe("-3.25×")
		expect(format(-0.001, "percentage_points", 1)).toBe("0.0 pp")
	})

	test("null-like and non-finite values show a dash", () => {
		for (const id of formatIds) {
			expect(format(Number.NEGATIVE_INFINITY, id)).toBe("–")
		}
	})

	test("decimals override the automatic amount", () => {
		expect(format(0.25, "cpu_cores", 2)).toBe("250.00 mCPU")
		expect(format(1234, "milliseconds_per_second", 2)).toBe("1.23k ms/s")
		expect(format(1536, "bytes_per_event", 0)).toBe("2 KiB/event")
		expect(format(3.25, "ratio", 0)).toBe("3×")
		expect(format(12, "per_second", 1)).toBe("12.0/s")
	})

	test("rounding promotes to the next unit at the boundary", () => {
		expect(format(999_999, "short_si")).toBe("1M")
		expect(format(0.99999, "cpu_cores", 1)).toBe("1.0 CPU")
		expect(format(3599.9, "core_seconds", 0)).toBe("1 core·h")
		expect(format(1_048_575, "bytes_per_hour", 0)).toBe("1 MiB/h")
	})

	test("datetime_s reads epoch seconds", () => {
		const seconds = Date.UTC(2026, 0, 5, 13, 4, 9) / 1000
		expect(format(seconds, "datetime_s")).toBe(
			format(seconds * 1000, "datetime")
		)
		expect(format(seconds, "datetime_s")).toContain("Jan 5, 2026")
	})

	test("every format has a sample that formats", () => {
		for (const id of formatIds) {
			expect(format(sampleValue(id), id)).not.toBe("–")
		}
	})
})

describe("defects", () => {
	test("invalid timestamps show a dash instead of throwing", () => {
		expect(format(8.7e15, "datetime")).toBe("–")
		expect(format(1e300, "datetime")).toBe("–")
		expect(format(1e13, "datetime_s")).toBe("–")
	})

	test("none keeps the locale and never shows negative zero", () => {
		expect(format(1234.5678, "none", 1, "de-DE")).toBe("1234,6")
		expect(format(-0.04, "none", 1)).toBe("0.0")
		expect(format(-0, "none", 1)).toBe("0.0")
	})

	test("decimals are clamped to 0-10", () => {
		expect(format(1.5, "number", -3)).toBe("2")
		expect(format(1.5, "number", 99)).toBe("1.5000000000")
		expect(format(1.5, "number", 2.4)).toBe("1.50")
		expect(format(1.5, "none", 99)).toBe("1.5000000000")
	})
})

describe("backend schema", () => {
	test("the schema enum lists exactly the frontend format ids", async () => {
		const schema = await Bun.file(
			new URL(
				"../../../backend/src/main/resources/dashboard/definition.schema.json",
				import.meta.url
			)
		).json()
		expect(schema.$defs.valueFormat.enum).toEqual([...formatIds])
	})
})
