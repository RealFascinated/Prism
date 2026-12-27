import { describe, expect, it } from "bun:test"
import {
	classifyTouchMove,
	hasScrollSettled,
	scrollSettleMs,
	touchSlop,
} from "@/lib/charts/touch-gesture"

describe("classifyTouchMove", () => {
	it.each([
		[2, 3, "pending"],
		[touchSlop + 4, 3, "scrub"],
		[-30, 10, "scrub"],
		[2, 20, "scroll"],
		[10, -10, "scroll"],
	] as const)(
		"classifies a move of (%i, %i) as %s",
		(deltaX, deltaY, expected) => {
			expect(classifyTouchMove(deltaX, deltaY)).toBe(expected)
		}
	)
})

describe("hasScrollSettled", () => {
	it("waits for the settle window after a scroll", () => {
		expect(hasScrollSettled(1000, 1000 - scrollSettleMs + 1)).toBe(false)
		expect(hasScrollSettled(1000, 1000 - scrollSettleMs)).toBe(true)
		expect(hasScrollSettled(1000, Number.NEGATIVE_INFINITY)).toBe(true)
	})
})
