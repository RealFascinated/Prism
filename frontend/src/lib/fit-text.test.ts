import { describe, expect, test } from "bun:test"
import { fitScale } from "./fit-text"

describe("fitScale", () => {
	test("keeps full size when the text already fits", () => {
		expect(fitScale(80, 200)).toBe(1)
		expect(fitScale(200, 200)).toBe(1)
	})

	test("shrinks proportionally when the text is wider than the space", () => {
		expect(fitScale(400, 200)).toBe(0.5)
	})

	test("ignores unmeasured sizes", () => {
		expect(fitScale(0, 200)).toBe(1)
		expect(fitScale(200, 0)).toBe(1)
	})
})
