import { describe, expect, test } from "bun:test"
import { placeTooltip } from "./tooltip-layout"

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
