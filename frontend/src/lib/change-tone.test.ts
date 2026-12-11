import { describe, expect, test } from "bun:test"
import { changeTone } from "./change-tone"

describe("changeTone", () => {
	test("is positive for an increase and negative for a decrease", () => {
		expect(changeTone(150, 100)).toBe("positive")
		expect(changeTone(50, 100)).toBe("negative")
		expect(changeTone(-50, -100)).toBe("positive")
		expect(changeTone(-150, -100)).toBe("negative")
	})

	test("is neutral for no change, including -0 and 0.0% displays", () => {
		expect(changeTone(100, 100)).toBe("neutral")
		expect(changeTone(-0, 0)).toBe("neutral")
		expect(changeTone(100.01, 100)).toBe("neutral")
		expect(changeTone(99.99, 100)).toBe("neutral")
	})

	test("is neutral without a usable previous value", () => {
		expect(changeTone(10, null)).toBe("neutral")
		expect(changeTone(null, 10)).toBe("neutral")
		expect(changeTone(10, 0)).toBe("neutral")
	})

	test("is neutral for infinite or NaN values", () => {
		expect(changeTone(Number.POSITIVE_INFINITY, 10)).toBe("neutral")
		expect(changeTone(10, Number.NEGATIVE_INFINITY)).toBe("neutral")
		expect(changeTone(Number.NaN, 10)).toBe("neutral")
		expect(changeTone(10, Number.NaN)).toBe("neutral")
	})
})
