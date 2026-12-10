import { describe, expect, test } from "bun:test"
import { placeTooltip } from "./tooltip-layout"

describe("placeTooltip", () => {
	const viewport = { x: 0, y: 0, width: 1000, height: 800 }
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

	test("respects a visual viewport offset by pinch zoom", () => {
		const zoomed = { x: 300, y: 200, width: 400, height: 400 }
		const placed = placeTooltip({ x: 310, y: 210 }, content, zoomed)
		expect(placed.x).toBe(324)
		expect(placed.y).toBe(208)
	})

	test("above placement centres over the finger and clears it", () => {
		const phone = { x: 0, y: 0, width: 390, height: 844 }
		expect(
			placeTooltip(
				{ x: 195, y: 500 },
				{ width: 150, height: 80 },
				phone,
				"above"
			)
		).toEqual({ x: 120, y: 392 })
	})

	test("above placement flips below near the top", () => {
		const phone = { x: 0, y: 0, width: 390, height: 844 }
		expect(
			placeTooltip(
				{ x: 195, y: 60 },
				{ width: 150, height: 80 },
				phone,
				"above"
			).y
		).toBe(88)
	})

	test("above placement is clamped horizontally on a narrow screen", () => {
		const phone = { x: 0, y: 0, width: 390, height: 844 }
		expect(
			placeTooltip(
				{ x: 380, y: 500 },
				{ width: 300, height: 80 },
				phone,
				"above"
			).x
		).toBe(82)
		expect(
			placeTooltip({ x: 5, y: 500 }, { width: 300, height: 80 }, phone, "above")
				.x
		).toBe(8)
	})
})
