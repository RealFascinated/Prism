import { describe, expect, it } from "bun:test"
import {
	classifyTouchMove,
	hasScrollSettled,
	scrollSettleMs,
	touchSlop,
} from "./touch-gesture"

describe("classifyTouchMove", () => {
	it("stays pending below the slop", () => {
		expect(classifyTouchMove(2, 3)).toBe("pending")
	})

	it("treats mostly horizontal movement as a scrub", () => {
		expect(classifyTouchMove(touchSlop + 4, 3)).toBe("scrub")
		expect(classifyTouchMove(-30, 10)).toBe("scrub")
	})

	it("treats mostly vertical movement as a scroll", () => {
		expect(classifyTouchMove(2, 20)).toBe("scroll")
		expect(classifyTouchMove(10, -10)).toBe("scroll")
	})
})

describe("hasScrollSettled", () => {
	it("waits for the settle window after a scroll", () => {
		expect(hasScrollSettled(1000, 1000 - scrollSettleMs + 1)).toBe(false)
		expect(hasScrollSettled(1000, 1000 - scrollSettleMs)).toBe(true)
		expect(hasScrollSettled(1000, Number.NEGATIVE_INFINITY)).toBe(true)
	})
})
