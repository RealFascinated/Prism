import { describe, expect, test } from "bun:test"
import { barWidthPixels } from "@/lib/charts/bar-width"

describe("barWidthPixels", () => {
	test("grows with the bucket until the cap, and stays between 1 and the cap", () => {
		expect(barWidthPixels(300, 30 * 86400, 86400)).toBeCloseTo(8)
		expect(barWidthPixels(300, 30 * 86400, 2 * 86400)).toBeCloseTo(16)
		expect(barWidthPixels(900, 3600, 86400)).toBe(24)
		expect(barWidthPixels(900, 3600, 2 * 86400)).toBe(24)
		expect(barWidthPixels(900, 365 * 86400, 60)).toBe(1)
		expect(barWidthPixels(900, 0, 60)).toBe(1)
	})
})
