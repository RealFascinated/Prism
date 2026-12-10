import { describe, expect, test } from "bun:test"
import { bucketSeconds, chartRange } from "./time-series-range"

const hour = 3600
const day = 86400

describe("chartRange", () => {
	test("keeps the first to last bucket axis when the range holds several buckets", () => {
		const timestamps = [0, hour, 2 * hour, 3 * hour]
		expect(chartRange(timestamps, hour, 1200, 3 * hour + 600)).toEqual({
			min: 0,
			max: 3 * hour,
			positions: timestamps,
		})
	})

	test("pins a short range inside one coarse bucket to the requested range", () => {
		const from = day + 10 * hour
		const to = from + 1800
		expect(chartRange([day], day, from, to)).toEqual({
			min: from,
			max: to,
			positions: [from + 900],
		})
	})

	test("draws each bucket at the middle of its visible part across a bucket edge", () => {
		const range = chartRange([0, day], day, day - 600, day + 600)
		expect(range.min).toBe(day - 600)
		expect(range.max).toBe(day + 600)
		expect(range.positions).toEqual([day - 300, day + 300])
	})

	test("has no axis ends without buckets", () => {
		expect(chartRange([], day, 0, 100)).toEqual({
			min: undefined,
			max: undefined,
			positions: [],
		})
	})
})

describe("bucketSeconds", () => {
	test("uses the bucket spacing", () => {
		expect(bucketSeconds([0, 300, 600], 0, 900)).toBe(300)
	})

	test("uses the window length for a single bucket", () => {
		expect(bucketSeconds([day], day, 2 * day)).toBe(day)
	})
})
