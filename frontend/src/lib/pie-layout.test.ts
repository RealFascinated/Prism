import { describe, expect, test } from "bun:test"
import { pieLegendPlacement, pieSliceLabel } from "./pie-layout"

const parts = { name: "Fabric", amount: "5", percent: "100.0%" }

describe("pieLegendPlacement", () => {
	test("hides only when hidden", () => {
		expect(pieLegendPlacement("hidden", 400)).toBe("none")
		expect(pieLegendPlacement("bottom", 400)).toBe("top")
		expect(pieLegendPlacement("right", 400)).toBe("right")
	})

	test("moves a short panel's legend to the right instead of dropping it", () => {
		expect(pieLegendPlacement("bottom", 100)).toBe("right")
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
