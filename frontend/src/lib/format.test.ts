import { describe, expect, test } from "bun:test"
import {
	bucketNeedsSeconds,
	formatDate,
	formatTooltipTime,
} from "./format"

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
