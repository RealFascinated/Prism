import { afterAll, beforeAll, describe, expect, test } from "bun:test"
import {
	bucketNeedsSeconds,
	formatDate,
	formatRelativeTime,
	formatTooltipTime,
} from "@/lib/format/format"

// Bun runs tests in UTC by default, which would hide code that reads local time.
const originalTimeZone = process.env.TZ
beforeAll(() => {
	process.env.TZ = "America/Los_Angeles"
})
afterAll(() => {
	process.env.TZ = originalTimeZone ?? "UTC"
})

const instant = Date.UTC(2026, 11, 9, 23, 30)

describe("date formatting", () => {
	test("always renders UTC, whatever the runtime timezone", () => {
		expect(formatDate("2026-12-09T23:30:00Z", "en-US")).toBe("Dec 9, 2026")
		expect(formatTooltipTime(instant, "en-US", 60)).toBe("Dec 9, 11:30 PM")
	})
})

describe("tooltip seconds", () => {
	test("only buckets that are not whole minutes show seconds", () => {
		expect(bucketNeedsSeconds(1)).toBe(true)
		expect(bucketNeedsSeconds(30)).toBe(true)
		expect(bucketNeedsSeconds(90)).toBe(true)
		expect(bucketNeedsSeconds(60)).toBe(false)
		expect(bucketNeedsSeconds(3600)).toBe(false)
	})
})

describe("relative time", () => {
	test.each([
		[
			"the largest unit that fits",
			instant - 3 * 3_600_000 - 59_000,
			"3 hours ago",
		],
		["a day back as yesterday", instant - 86_400_000, "yesterday"],
		["weeks inside the window", instant - 15 * 86_400_000, "2 weeks ago"],
		["a date from 30 days on", instant - 30 * 86_400_000, "Nov 9, 23:30"],
	])("shows %s", (_name, value, expected) => {
		expect(formatRelativeTime(value, instant, "en-US")).toBe(expected)
	})
})
