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

	test.each([
		[10, null],
		[null, 10],
		[10, 0],
		[Number.POSITIVE_INFINITY, 10],
		[10, Number.NEGATIVE_INFINITY],
		[Number.NaN, 10],
		[10, Number.NaN],
	])("is neutral without a usable value (%p, %p)", (current, previous) => {
		expect(changeTone(current, previous)).toBe("neutral")
	})
})
