import { describe, expect, test } from "bun:test"
import {
	formatClockTime,
	formatDate,
	formatRangeBound,
	formatTooltipTime,
} from "./format"

const instant = Date.UTC(2026, 11, 9, 23, 30)

describe("date formatting", () => {
	test("always renders UTC, whatever the runtime timezone", () => {
		expect(formatClockTime(instant, "en-US")).toBe("23:30")
		expect(formatDate("2026-12-09T23:30:00Z", "en-US")).toBe("Dec 9, 2026")
		expect(formatRangeBound(new Date(instant), "en-US", false)).toBe(
			"Dec 9, 23:30"
		)
		expect(formatRangeBound(new Date(instant), "en-US", true)).toBe(
			"Dec 9, 2026, 23:30"
		)
		expect(formatTooltipTime(instant, "en-US")).toBe("Dec 9, 11:30 PM")
	})

	test("follows the given locale", () => {
		expect(formatDate("2026-12-09T10:00:00Z", "de-DE")).toBe("9. Dez. 2026")
	})

	test("shows Never for a missing date", () => {
		expect(formatDate(undefined, "en-US")).toBe("Never")
	})
})
