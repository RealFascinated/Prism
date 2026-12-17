import { describe, expect, test } from "bun:test"
import {
	defaultGameTimeRange,
	gamePageSearchSchema,
	gameRefreshIntervalMs,
	resolveGameRange,
} from "./game-page"

describe("gamePageSearchSchema", () => {
	test("drops values that do not parse so the page uses its defaults", () => {
		expect(
			gamePageSearchSchema.parse({ compare: "yes", refresh: 5, server: 1 })
		).toEqual({})
	})
})

describe("resolveGameRange", () => {
	const now = Date.UTC(2026, 0, 31)

	test("uses the URL's range when it is valid, and the default range when the URL names none", () => {
		expect(resolveGameRange({}, now)).toEqual(defaultGameTimeRange)
		expect(resolveGameRange({ from: "now-7d", to: "now" }, now)).toEqual({
			from: "now-7d",
			to: "now",
		})
	})
})

describe("gameRefreshIntervalMs", () => {
	test("is off when the URL names no interval, and converts it to milliseconds otherwise", () => {
		expect(gameRefreshIntervalMs({})).toBe(false)
		expect(gameRefreshIntervalMs({ refresh: "1m" })).toBe(60_000)
	})
})
