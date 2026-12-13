import { describe, expect, test } from "bun:test"
import { correctedMargin, placeTooltip } from "./tooltip-layout"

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
		const placed = placeTooltip({ x: 900, y: 400 }, content, viewport)
		expect(placed.x + content.width).toBeLessThan(900)
	})

	test("stays inside the viewport at the bottom and top", () => {
		const bottom = placeTooltip({ x: 100, y: 790 }, content, viewport)
		expect(bottom.y + content.height).toBeLessThanOrEqual(viewport.height)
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

describe("placeTooltip in a zoomed or scrolled viewport", () => {
	const content = { width: 150, height: 60 }

	test("keeps the same distance from the pointer wherever the viewport sits", () => {
		const baselineGap =
			placeTooltip(
				{ x: 300, y: 300 },
				content,
				{ x: 0, y: 0, width: 1000, height: 800 }
			).x - 300
		for (const offset of [0, 400, 5000]) {
			const viewport = { x: offset, y: offset, width: 1000, height: 800 }
			const pointer = { x: offset + 300, y: offset + 300 }
			const placed = placeTooltip(pointer, content, viewport)
			expect(placed.x - pointer.x).toBe(baselineGap)
			expect(placed.y + content.height / 2 - pointer.y).toBe(0)
		}
	})

	test("sits above a finger and flips below near the top", () => {
		const viewport = { x: 0, y: 0, width: 390, height: 700 }
		expect(placeTooltip({ x: 200, y: 400 }, content, viewport, "above").y).toBe(
			312
		)
		expect(placeTooltip({ x: 200, y: 40 }, content, viewport, "above").y).toBe(
			68
		)
	})

	test("stays inside a pinch-zoomed visual viewport", () => {
		const viewport = { x: 120, y: 80, width: 200, height: 300 }
		const placed = placeTooltip({ x: 310, y: 90 }, content, viewport)
		expect(placed.x).toBeGreaterThanOrEqual(viewport.x)
		expect(placed.x + content.width).toBeLessThanOrEqual(
			viewport.x + viewport.width
		)
		expect(placed.x + content.width).toBeLessThan(310)
		expect(placed.y).toBeGreaterThanOrEqual(viewport.y)
	})
})

describe("correctedMargin", () => {
	test("adds the missing distance to the current margin", () => {
		expect(
			correctedMargin({ x: 0, y: -10 }, { x: 125, y: 668 }, { x: 125, y: 46 })
		).toEqual({ x: 0, y: -632 })
	})

	test("leaves a correctly drawn tooltip alone", () => {
		expect(
			correctedMargin({ x: 3, y: 4 }, { x: 50, y: 60 }, { x: 50, y: 60 })
		).toEqual({ x: 3, y: 4 })
	})
})
