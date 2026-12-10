import { describe, expect, test } from "bun:test"
import {
	type PieBox,
	pieLayout,
	pieLegendPlacement,
	pieSliceLabel,
} from "./pie-layout"

const parts = { name: "Fabric", amount: "5", percent: "100.0%" }

const sizes = [
	[200, 180],
	[300, 200],
	[360, 240],
	[400, 120],
	[600, 300],
	[900, 400],
] as const
const legends = ["top", "bottom", "right", "hidden"] as const

function inside(inner: PieBox, outer: PieBox) {
	return (
		inner.x >= outer.x - 0.5 &&
		inner.y >= outer.y - 0.5 &&
		inner.x + inner.width <= outer.x + outer.width + 0.5 &&
		inner.y + inner.height <= outer.y + outer.height + 0.5
	)
}

function overlaps(first: PieBox, second: PieBox) {
	return (
		first.x < second.x + second.width &&
		second.x < first.x + first.width &&
		first.y < second.y + second.height &&
		second.y < first.y + first.height
	)
}

describe("pieLegendPlacement", () => {
	test("hides only when hidden", () => {
		expect(pieLegendPlacement("hidden", 600, 400)).toBe("none")
		expect(pieLegendPlacement("top", 600, 400)).toBe("top")
		expect(pieLegendPlacement("bottom", 600, 400)).toBe("bottom")
		expect(pieLegendPlacement("right", 600, 400)).toBe("right")
	})

	test("a right legend drops to the bottom on a narrow container", () => {
		expect(pieLegendPlacement("right", 300, 400)).toBe("bottom")
	})

	test("a short wide container moves a top or bottom legend to the right", () => {
		expect(pieLegendPlacement("bottom", 600, 100)).toBe("right")
		expect(pieLegendPlacement("top", 300, 100)).toBe("top")
	})
})

describe("pieLayout", () => {
	for (const [width, height] of sizes) {
		for (const legend of legends) {
			for (const labelLines of [0, 1, 2] as const) {
				test(`${width}x${height} legend ${legend}, labels ${labelLines}: ring, labels and legend fit without overlap`, () => {
					const layout = pieLayout({
						legend,
						width,
						height,
						donut: true,
						labelLines,
					})
					const container = { x: 0, y: 0, width, height }
					const [centerX, centerY] = layout.center
					const ring = {
						x: centerX - layout.outerRadius,
						y: centerY - layout.outerRadius,
						width: 2 * layout.outerRadius,
						height: 2 * layout.outerRadius,
					}
					expect(inside(layout.plotBox, container)).toBe(true)
					expect(inside(ring, layout.plotBox)).toBe(true)
					expect(layout.innerRadius).toBeLessThan(layout.outerRadius)
					if (layout.labelLines > 0) {
						const reach = layout.outerRadius + 16 + layout.labelWidth
						expect(
							inside(
								{
									x: centerX - reach,
									y: centerY - layout.outerRadius - 8 - layout.labelLines * 7,
									width: 2 * reach,
									height: 2 * (layout.outerRadius + 8 + layout.labelLines * 7),
								},
								layout.plotBox
							)
						).toBe(true)
					}
					if (layout.legendBox) {
						expect(inside(layout.legendBox, container)).toBe(true)
						expect(overlaps(layout.legendBox, layout.plotBox)).toBe(false)
					} else {
						expect(legend).toBe("hidden")
					}
				})
			}
		}
	}

	test("labels are dropped when they would shrink the ring too far", () => {
		const layout = pieLayout({
			legend: "hidden",
			width: 200,
			height: 180,
			donut: true,
			labelLines: 2,
		})
		expect(layout.labelLines).toBe(0)
		expect(layout.outerRadius).toBeGreaterThan(60)
	})

	test("labels stay on a wide panel", () => {
		const layout = pieLayout({
			legend: "right",
			width: 900,
			height: 400,
			donut: false,
			labelLines: 1,
		})
		expect(layout.labelLines).toBe(1)
		expect(layout.innerRadius).toBe(0)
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
