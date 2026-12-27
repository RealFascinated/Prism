import { describe, expect, test } from "bun:test"
import {
	alignToBuckets,
	previousPeriodTotal,
} from "@/lib/format/previous-period"

describe("alignToBuckets", () => {
	test("pads a shorter previous period with null and cuts a longer one", () => {
		expect(alignToBuckets([1, 2], 4)).toEqual([1, 2, null, null])
		expect(alignToBuckets([1, 2, 3], 2)).toEqual([1, 2])
	})
})

describe("previousPeriodTotal", () => {
	test("sums the series per bucket and leaves a bucket null when no series has a value", () => {
		expect(
			previousPeriodTotal(
				[
					[1, null, 2],
					[3, null, null],
				],
				3
			).values
		).toEqual([4, null, 2])
	})
})
