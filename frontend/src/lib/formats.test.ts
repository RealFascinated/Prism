import { describe, expect, test } from "bun:test"
import {
	type FormatId,
	formatGroups,
	formatIds,
	formatLabels,
	formatValue,
	isFormatId,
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
		expect(isFormatId("bytes")).toBe(true)
		expect(isFormatId("furlongs")).toBe(false)
	})
})

describe("edge values", () => {
	test("non-finite values show a dash in every format", () => {
		for (const id of formatIds) {
			expect(format(Number.NaN, id)).toBe("–")
			expect(format(Number.POSITIVE_INFINITY, id)).toBe("–")
		}
	})

	test("zero", () => {
		expect(format(0, "number")).toBe("0")
		expect(format(0, "short")).toBe("0")
		expect(format(0, "bytes")).toBe("0 B")
		expect(format(0, "duration_ms")).toBe("0 ms")
		expect(format(0, "percent")).toBe("0%")
		expect(format(0, "currency_usd")).toBe("$0.00")
	})

	test("negative values keep the sign, tiny negatives lose it", () => {
		expect(format(-1234.5, "number")).toBe("-1,234.5")
		expect(format(-1500, "short")).toBe("-1.5K")
		expect(format(-2048, "bytes")).toBe("-2 KiB")
		expect(format(-0.001, "number")).toBe("0")
		expect(format(-0.001, "number", 1)).toBe("0.0")
	})
})

describe("none and number", () => {
	test("none is raw", () => {
		expect(format(1234.5678, "none")).toBe("1234.5678")
		expect(format(1234.5678, "none", 1)).toBe("1234.6")
	})

	test("number groups by locale", () => {
		expect(format(1234567.891, "number")).toBe("1,234,567.89")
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

	test("milliseconds and seconds", () => {
		expect(format(1234.5, "milliseconds")).toBe("1,234.5 ms")
		expect(format(3, "seconds", 1)).toBe("3.0 s")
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
		expect(format(Date.UTC(2026, 0, 5, 13, 4, 9), "datetime")).toEndWith(
			"UTC"
		)
	})
})
