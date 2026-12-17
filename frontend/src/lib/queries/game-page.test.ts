import { describe, expect, test } from "bun:test"
import {
	defaultGameTimeRange,
	gamePageSearchSchema,
	gameRefreshIntervalMs,
	resolveGameRange,
} from "./game-page"

describe("gamePageSearchSchema", () => {
	test("round-trips range, refresh, server and compare", () => {
		const search = {
			from: "now-7d",
			to: "now",
			refresh: "1m",
			server: "lobby-1",
			compare: true,
		}
		expect(gamePageSearchSchema.parse(search)).toEqual(search)
	})

	test("drops values that do not parse so the page uses its defaults", () => {
		expect(
			gamePageSearchSchema.parse({ compare: "yes", refresh: 5, server: 1 })
		).toEqual({})
	})

	test("keeps an empty URL empty", () => {
		expect(gamePageSearchSchema.parse({})).toEqual({})
	})
})

describe("resolveGameRange", () => {
	const now = Date.UTC(2026, 0, 31)

	test("uses the default range when the URL names none", () => {
		expect(resolveGameRange({}, now)).toEqual(defaultGameTimeRange)
	})

	test("uses the URL's range when it is valid", () => {
		expect(resolveGameRange({ from: "now-7d", to: "now" }, now)).toEqual({
			from: "now-7d",
			to: "now",
		})
	})
})

describe("gameRefreshIntervalMs", () => {
	test("is off when the URL names no interval", () => {
		expect(gameRefreshIntervalMs({})).toBe(false)
	})

	test("converts the URL's interval to milliseconds", () => {
		expect(gameRefreshIntervalMs({ refresh: "1m" })).toBe(60_000)
	})
})
