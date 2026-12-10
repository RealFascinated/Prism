import { describe, expect, test } from "bun:test"
import { capTooltipRows, placeTooltip, tooltipRowLimit } from "./tooltip-layout"

describe("tooltipRowLimit", () => {
	test("grows with the viewport", () => {
		expect(tooltipRowLimit(1000)).toBeGreaterThan(tooltipRowLimit(600))
	})

	test("always leaves a few rows", () => {
		expect(tooltipRowLimit(50)).toBe(3)
	})
})

describe("capTooltipRows", () => {
	test("keeps every row under the limit", () => {
		expect(capTooltipRows([1, 2, 3], 3)).toEqual({
			shown: [1, 2, 3],
			hidden: 0,
		})
	})

	test("keeps the first rows and counts the rest", () => {
		expect(capTooltipRows([1, 2, 3, 4, 5], 2)).toEqual({
			shown: [1, 2],
			hidden: 3,
		})
	})
})

describe("placeTooltip", () => {
	const viewport = { width: 1000, height: 800 }
	const content = { width: 200, height: 300 }

	test("sits right of the pointer, centred vertically", () => {
		expect(placeTooltip({ x: 100, y: 400 }, content, viewport)).toEqual({
			x: 114,
			y: 250,
		})
	})

	test("flips left near the right edge", () => {
		expect(placeTooltip({ x: 900, y: 400 }, content, viewport).x).toBe(686)
	})

	test("stays inside the viewport at the bottom and top", () => {
		expect(placeTooltip({ x: 100, y: 790 }, content, viewport).y).toBe(492)
		expect(placeTooltip({ x: 100, y: 5 }, content, viewport).y).toBe(8)
	})

	test("pins to the top margin when taller than the viewport", () => {
		expect(
			placeTooltip({ x: 100, y: 400 }, { width: 200, height: 900 }, viewport).y
		).toBe(8)
	})
})
