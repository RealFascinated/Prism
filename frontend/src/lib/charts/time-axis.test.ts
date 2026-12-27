import { describe, expect, test } from "bun:test"
import { timeAxisStep } from "@/lib/charts/time-axis"

const hour = 3600
const day = 24 * hour

describe("timeAxisStep", () => {
	test.each([
		["whole days across months", 900, 29 * day, day, 3 * day],
		["fewer labels on a narrow chart", 250, 29 * day, day, 10 * day],
		["whole days for sub-day buckets", 900, 30 * day, 6 * hour, 3 * day],
		["clock times within a day", 900, day, 300, 2 * hour],
		["never finer than the buckets", 900, 2 * day, day, day],
		["whole years past the longest step", 250, 1000 * day, day, 730 * day],
	])("%s", (_name, plotPixels, span, minimum, expected) => {
		expect(timeAxisStep(plotPixels, span, minimum)).toBe(expected)
	})
})
