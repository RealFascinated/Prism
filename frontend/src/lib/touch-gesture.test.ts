import { describe, expect, test } from "bun:test"
import {
	classifyTouch,
	hasScrollSettled,
	scrollSettleMs,
	tapMaxDurationMs,
	touchSlop,
} from "./touch-gesture"

describe("classifyTouch", () => {
	test("a finger resting within the slop is pending until it lifts", () => {
		expect(classifyTouch({ dx: 2, dy: 3, durationMs: 50, ended: false })).toBe(
			"pending"
		)
	})

	test("a quick lift without movement is a tap", () => {
		expect(classifyTouch({ dx: 1, dy: 1, durationMs: 120, ended: true })).toBe(
			"tap"
		)
	})

	test("a long press is not a tap", () => {
		expect(
			classifyTouch({
				dx: 0,
				dy: 0,
				durationMs: tapMaxDurationMs + 1,
				ended: true,
			})
		).toBe("pending")
	})

	test("horizontal movement past the slop scrubs", () => {
		expect(
			classifyTouch({ dx: touchSlop + 4, dy: 3, durationMs: 80, ended: false })
		).toBe("scrub")
		expect(
			classifyTouch({ dx: -30, dy: 10, durationMs: 80, ended: true })
		).toBe("scrub")
	})

	test("vertical movement past the slop scrolls", () => {
		expect(classifyTouch({ dx: 2, dy: 20, durationMs: 80, ended: false })).toBe(
			"scroll"
		)
		expect(
			classifyTouch({ dx: 10, dy: -10, durationMs: 80, ended: true })
		).toBe("scroll")
	})
})

describe("hasScrollSettled", () => {
	test("waits for the settle window after the last scroll", () => {
		expect(hasScrollSettled(1000 + scrollSettleMs - 1, 1000)).toBe(false)
		expect(hasScrollSettled(1000 + scrollSettleMs, 1000)).toBe(true)
	})
})
