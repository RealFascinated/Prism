import { describe, expect, test } from "bun:test"
import {
	isCustomRangeEmpty,
	isLabelFilterReady,
} from "@/components/project-settings/data/metric-data-selection"

describe("regression: metric data deletion needs its filters", () => {
	test("a custom range with both ends empty is blocked, one empty end is allowed", () => {
		expect(isCustomRangeEmpty("", "")).toBe(true)
		expect(isCustomRangeEmpty("2026-01-01 00:00", "")).toBe(false)
		expect(isCustomRangeEmpty("", "2026-01-01 00:00")).toBe(false)
	})

	test("a chosen label key is not ready until its values loaded with a value", () => {
		expect(
			isLabelFilterReady({ labelChosen: false, valuesLoaded: false, value: "" })
		).toBe(true)
		expect(
			isLabelFilterReady({ labelChosen: true, valuesLoaded: false, value: "" })
		).toBe(false)
		expect(
			isLabelFilterReady({ labelChosen: true, valuesLoaded: true, value: "" })
		).toBe(false)
		expect(
			isLabelFilterReady({ labelChosen: true, valuesLoaded: true, value: "eu" })
		).toBe(true)
	})
})
