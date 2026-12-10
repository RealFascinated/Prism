import { describe, expect, test } from "bun:test"
import { legendRightWidth } from "./chart-theme"
import { pieCenter, pieLegendPlacement, pieSliceLabel } from "./pie-layout"

const parts = { name: "Fabric", amount: "5", percent: "100.0%" }

describe("pieLegendPlacement", () => {
	test("hides only when hidden", () => {
		expect(pieLegendPlacement("hidden", 400)).toBe("none")
		expect(pieLegendPlacement("top", 400)).toBe("top")
		expect(pieLegendPlacement("bottom", 400)).toBe("bottom")
		expect(pieLegendPlacement("right", 400)).toBe("right")
	})

	test("moves a short panel's legend to the right instead of dropping it", () => {
		expect(pieLegendPlacement("bottom", 100)).toBe("right")
		expect(pieLegendPlacement("top", 100)).toBe("right")
	})
})

describe("pieCenter", () => {
	test("a right legend reserves its width", () => {
		expect(pieCenter("right", 600)).toEqual([
			(600 - legendRightWidth) / 2,
			"50%",
		])
		expect(pieCenter("right", 100)).toEqual([0, "50%"])
	})

	test("an unmeasured width centres the ring", () => {
		expect(pieCenter("right", Number.POSITIVE_INFINITY)).toEqual(["50%", "50%"])
	})

	test("the ring moves away from a top or bottom legend", () => {
		expect(pieCenter("top", 600)).toEqual(["50%", "56%"])
		expect(pieCenter("bottom", 600)).toEqual(["50%", "44%"])
		expect(pieCenter("none", 600)).toEqual(["50%", "50%"])
	})
})

describe("pieSliceLabel", () => {
	test("no label when a legend is shown and no values are chosen", () => {
		expect(pieSliceLabel(undefined, true, parts)).toBeUndefined()
	})

	test("name and percent when the legend is off", () => {
		expect(pieSliceLabel(undefined, false, parts)).toBe("Fabric\n100.0%")
		expect(pieSliceLabel("both", false, parts)).toBe("Fabric\n5 (100.0%)")
	})

	test("only the chosen figure beside a legend", () => {
		expect(pieSliceLabel("value", true, parts)).toBe("5")
	})
})
