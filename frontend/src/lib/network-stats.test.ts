import { describe, expect, test } from "bun:test"
import {
	acquisitionRows,
	bucketSecondsOf,
	isPresenceStale,
	isWindowComplete,
	isWindowProvisional,
	lowestTick,
	windowChange,
} from "./network-stats"

const now = Date.UTC(2026, 11, 17, 12)

describe("isPresenceStale", () => {
	test("turns stale only after 150 seconds without a newer answer", () => {
		expect(isPresenceStale(now - 150_000, now)).toBe(false)
		expect(isPresenceStale(now - 150_001, now)).toBe(true)
	})
})

describe("isWindowProvisional", () => {
	test("marks a window that ended within the last day as provisional", () => {
		expect(isWindowProvisional(now - 23 * 3_600_000, now)).toBe(true)
		expect(isWindowProvisional(now - 25 * 3_600_000, now)).toBe(false)
	})
})

describe("isWindowComplete", () => {
	test("accepts a window that starts exactly at the first covered instant", () => {
		expect(isWindowComplete(now, now)).toBe(true)
		expect(isWindowComplete(now - 1, now)).toBe(false)
	})
})

describe("windowChange", () => {
	test("has no baseline when the previous window is empty", () => {
		expect(windowChange(120, 0, true)).toEqual({ state: "no_baseline" })
	})

	test("is unavailable when the previous window is incomplete or unknown", () => {
		expect(windowChange(120, 100, false)).toEqual({ state: "unavailable" })
		expect(windowChange(120, null, true)).toEqual({ state: "unavailable" })
		expect(windowChange(null, 100, true)).toEqual({ state: "unavailable" })
	})

	test("reports the absolute delta and the percentage of a decrease", () => {
		expect(windowChange(75, 100, true)).toEqual({
			state: "change",
			delta: -25,
			percent: -25,
		})
	})
})

describe("acquisitionRows", () => {
	test("takes shares against the whole scoped population, not the listed groups", () => {
		const rows = acquisitionRows(
			{
				total: 200,
				incomplete: 0,
				groups: [{ value: "play.example", count: 100 }],
				remainder: 50,
			},
			"Other",
			"Unknown"
		)

		expect(rows).toEqual([
			{ label: "play.example", count: 100, share: 0.5 },
			{ label: "Other", count: 50, share: 0.25 },
		])
	})

	test("leaves out the remainder row when nothing is left over", () => {
		const rows = acquisitionRows(
			{
				total: 10,
				incomplete: 0,
				groups: [{ value: "java", count: 10 }],
				remainder: 0,
			},
			"Other",
			"Unknown"
		)

		expect(rows.map((row) => row.label)).toEqual(["java"])
	})

	test("shows no share when the scoped population is empty", () => {
		const rows = acquisitionRows(
			{
				total: 0,
				incomplete: 0,
				groups: [{ value: "java", count: 0 }],
				remainder: 0,
			},
			"Other",
			"Unknown"
		)

		expect(rows[0].share).toBeNull()
	})

	test("labels a group with no value with the unknown label", () => {
		const rows = acquisitionRows(
			{
				total: 4,
				incomplete: 0,
				groups: [{ count: 4 }],
				remainder: 0,
			},
			"Other",
			"Unknown"
		)

		expect(rows.map((row) => row.label)).toEqual(["Unknown"])
	})
})

describe("bucketSecondsOf", () => {
	test("reads the bucket width from the first two bucket starts", () => {
		expect(bucketSecondsOf([0, 300, 600], 0, 900)).toBe(300)
	})

	test("uses the whole range when there is only one bucket", () => {
		expect(bucketSecondsOf([0], 0, 3600)).toBe(3600)
	})
})

describe("lowestTick", () => {
	test("skips servers without a reading and keeps the first of a tie", () => {
		const lowest = lowestTick([
			{ serverId: "a", current: 10, peak: 12, tick: null },
			{ serverId: "b", current: 8, peak: 9, tick: 18.2 },
			{ serverId: "c", current: 5, peak: 6, tick: 18.2 },
		])

		expect(lowest?.serverId).toBe("b")
	})

	test("is undefined when no server reports a tick rate", () => {
		expect(
			lowestTick([{ serverId: "a", current: 1, peak: 1, tick: null }])
		).toBeUndefined()
	})
})
