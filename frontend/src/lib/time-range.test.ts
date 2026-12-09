import { describe, expect, test } from "bun:test"
import {
	formatTimeRange,
	isStorableTimePoint,
	parseTimePoint,
	rangeFromSearch,
	shiftTimeRange,
	validateTimeRange,
	zoomOutTimeRange,
} from "./time-range"

const now = new Date(Date.UTC(2026, 11, 9, 10, 30, 15))
const minute = 60_000
const day = 86_400_000

describe("parseTimePoint", () => {
	test("parses now and relative offsets", () => {
		expect(parseTimePoint("now", now)?.getTime()).toBe(now.getTime())
		expect(parseTimePoint("now-30m", now)?.getTime()).toBe(
			now.getTime() - 30 * minute
		)
		expect(parseTimePoint("now-7d", now)?.getTime()).toBe(
			now.getTime() - 7 * day
		)
	})

	test("rounds to the start of a day and a Monday-based week", () => {
		expect(parseTimePoint("now/d", now)).toEqual(
			new Date(Date.UTC(2026, 11, 9))
		)
		expect(parseTimePoint("now-1d/d", now)).toEqual(
			new Date(Date.UTC(2026, 11, 8))
		)
		expect(parseTimePoint("now/w", now)).toEqual(
			new Date(Date.UTC(2026, 11, 7))
		)
	})

	test("parses browser-time dates", () => {
		expect(parseTimePoint("2026-12-03 10:00", now)).toEqual(
			new Date(Date.UTC(2026, 11, 3, 10, 0))
		)
		expect(parseTimePoint("2026-12-03", now)).toEqual(
			new Date(Date.UTC(2026, 11, 3))
		)
	})

	test("parses ISO instants", () => {
		expect(parseTimePoint("2026-12-03T10:00:00.000Z", now)?.toISOString()).toBe(
			"2026-12-03T10:00:00.000Z"
		)
	})

	test("rejects anything else", () => {
		for (const text of [
			"",
			"yesterday",
			"now+1d",
			"2026-13-01 10:00",
			"2026-12-03 25:00",
			"now-d",
		]) {
			expect(parseTimePoint(text, now)).toBeNull()
		}
	})
})

describe("validateTimeRange", () => {
	test("accepts a normal range", () => {
		expect(validateTimeRange({ from: "now-7d", to: "now" }, now)).toEqual({})
	})

	test("flags bad, reversed, future and too long ranges", () => {
		expect(validateTimeRange({ from: "x", to: "now" }, now).from).toBeDefined()
		expect(validateTimeRange({ from: "now", to: "now-1h" }, now).range).toBe(
			"From must be before To."
		)
		expect(
			validateTimeRange({ from: "now-1h", to: "2026-12-20 00:00" }, now).to
		).toBe("To can't be in the future.")
		expect(validateTimeRange({ from: "now-401d", to: "now" }, now).range).toBe(
			"The range can be at most 400 days."
		)
	})
})

describe("rangeFromSearch", () => {
	const fallback = { from: "now-24h", to: "now" }

	test("falls back when params are missing or invalid", () => {
		expect(rangeFromSearch({}, fallback, now)).toEqual(fallback)
		expect(rangeFromSearch({ from: "junk", to: "now" }, fallback, now)).toEqual(
			fallback
		)
	})

	test("uses valid params", () => {
		expect(
			rangeFromSearch({ from: "now-2d", to: "now" }, fallback, now)
		).toEqual({ from: "now-2d", to: "now" })
	})
})

describe("shiftTimeRange", () => {
	const range = {
		from: new Date(Date.UTC(2026, 11, 2, 10)).toISOString(),
		to: new Date(Date.UTC(2026, 11, 8, 10)).toISOString(),
	}

	test("moves back by its own length", () => {
		expect(shiftTimeRange(range, "back", now)).toEqual({
			from: new Date(Date.UTC(2026, 10, 26, 10)).toISOString(),
			to: new Date(Date.UTC(2026, 11, 2, 10)).toISOString(),
		})
	})

	test("refuses to move past now", () => {
		expect(shiftTimeRange(range, "forward", now)).toBeNull()
		expect(
			shiftTimeRange({ from: "now-1h", to: "now" }, "forward", now)
		).toBeNull()
	})

	test("moves forward when there is room", () => {
		const earlier = {
			from: new Date(Date.UTC(2026, 10, 1)).toISOString(),
			to: new Date(Date.UTC(2026, 10, 2)).toISOString(),
		}
		expect(shiftTimeRange(earlier, "forward", now)?.to).toBe(
			new Date(Date.UTC(2026, 10, 3)).toISOString()
		)
	})
})

describe("zoomOutTimeRange", () => {
	test("keeps a range ending now relative", () => {
		expect(zoomOutTimeRange({ from: "now-7d", to: "now" }, now)).toEqual({
			from: "now-2w",
			to: "now",
		})
		expect(zoomOutTimeRange({ from: "now-90m", to: "now" }, now)).toEqual({
			from: "now-3h",
			to: "now",
		})
	})

	test("doubles an absolute range around its centre", () => {
		const range = {
			from: new Date(Date.UTC(2026, 10, 1)).toISOString(),
			to: new Date(Date.UTC(2026, 10, 3)).toISOString(),
		}
		expect(zoomOutTimeRange(range, now)).toEqual({
			from: new Date(Date.UTC(2026, 9, 31)).toISOString(),
			to: new Date(Date.UTC(2026, 10, 4)).toISOString(),
		})
	})

	test("caps at 400 days and stops there", () => {
		expect(zoomOutTimeRange({ from: "now-300d", to: "now" }, now)?.from).toBe(
			"now-400d"
		)
		expect(zoomOutTimeRange({ from: "now-400d", to: "now" }, now)).toBeNull()
	})
})

describe("formatTimeRange", () => {
	test("labels quick, relative and absolute ranges", () => {
		expect(formatTimeRange({ from: "now-7d", to: "now" }, now, "en-US")).toBe(
			"Last 7 days"
		)
		expect(formatTimeRange({ from: "now-10d", to: "now" }, now, "en-US")).toBe(
			"Last 10 days"
		)
		expect(
			formatTimeRange(
				{
					from: new Date(Date.UTC(2026, 11, 3, 10)).toISOString(),
					to: new Date(Date.UTC(2026, 11, 9, 10)).toISOString(),
				},
				now,
				"en-US"
			)
		).toBe("Dec 3, 10:00 → Dec 9, 10:00 UTC")
	})
})

describe("isStorableTimePoint", () => {
	test("accepts what a saved dashboard definition accepts", () => {
		expect(isStorableTimePoint("now")).toBe(true)
		expect(isStorableTimePoint("now-24h")).toBe(true)
		expect(isStorableTimePoint("2026-01-31T10:00:00Z")).toBe(true)
		expect(isStorableTimePoint("2026-01-31T10:00:00+02:00")).toBe(true)
	})

	test("rejects rounding, the picker's local form and junk", () => {
		expect(isStorableTimePoint("now/d")).toBe(false)
		expect(isStorableTimePoint("now-1d/d")).toBe(false)
		expect(isStorableTimePoint("2026-01-31 10:00")).toBe(false)
		expect(isStorableTimePoint("2026-01-31")).toBe(false)
		expect(isStorableTimePoint("tomorrow")).toBe(false)
	})
})
