import { describe, expect, test } from "bun:test"
import { type Threshold, thresholdColor } from "./thresholds"

const tps: Threshold[] = [
	{ op: "lt", value: 15, color: "red" },
	{ op: "lt", value: 19, color: "yellow" },
	{ op: "gte", value: 19, color: "green" },
]

describe("thresholdColor", () => {
	test("the first matching rule wins", () => {
		expect(thresholdColor(10, tps)).toBe("red")
		expect(thresholdColor(17, tps)).toBe("yellow")
		expect(thresholdColor(19, tps)).toBe("green")
	})

	test("every operator compares as named", () => {
		const rule = (op: Threshold["op"]) => [
			{ op, value: 5, color: "blue" as const },
		]
		expect(thresholdColor(5, rule("lt"))).toBeUndefined()
		expect(thresholdColor(5, rule("lte"))).toBe("blue")
		expect(thresholdColor(5, rule("eq"))).toBe("blue")
		expect(thresholdColor(6, rule("eq"))).toBeUndefined()
		expect(thresholdColor(5, rule("gte"))).toBe("blue")
		expect(thresholdColor(5, rule("gt"))).toBeUndefined()
	})

	test("no match, no value or no rules means the default colour", () => {
		expect(
			thresholdColor(25, [{ op: "gt", value: 50, color: "red" }])
		).toBeUndefined()
		expect(thresholdColor(null, tps)).toBeUndefined()
		expect(thresholdColor(1, undefined)).toBeUndefined()
	})
})
