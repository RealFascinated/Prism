import { describe, expect, test } from "bun:test"
import {
	type PieBox,
	pieLayout,
	pieLegendPlacement,
	pieSliceLabel,
} from "@/lib/panels/pie-layout"

const parts = { name: "Fabric", amount: "5", percent: "100.0%" }

/** Extreme sizes (smallest, widest, tallest) and one mid size, with each legend and label count that changes the layout. */
const layoutCases = [
	[200, 180, "hidden", 2],
	[200, 180, "right", 2],
	[400, 120, "bottom", 0],
	[400, 120, "top", 2],
	[300, 200, "right", 1],
	[360, 240, "bottom", 1],
	[900, 400, "right", 2],
	[900, 400, "hidden", 0],
] as const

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

	test("a right legend drops to the bottom on a narrow container, and a short wide container moves a top or bottom legend to the right", () => {
		expect(pieLegendPlacement("right", 300, 400)).toBe("bottom")
		expect(pieLegendPlacement("bottom", 600, 100)).toBe("right")
		expect(pieLegendPlacement("top", 300, 100)).toBe("top")
	})
})

describe("pieLayout", () => {
	test.each(layoutCases)(
		"%ix%i legend %s, labels %i: ring, labels and legend fit without overlap",
		(width, height, legend, labelLines) => {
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
				const horizontalReach = layout.outerRadius + layout.labelWidth
				expect(
					inside(
						{
							x: centerX - horizontalReach,
							y: centerY - layout.outerRadius,
							width: 2 * horizontalReach,
							height: 2 * layout.outerRadius,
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
		}
	)

	test("labels are dropped when they would shrink the ring too far, and stay on a wide panel", () => {
		const cramped = pieLayout({
			legend: "hidden",
			width: 200,
			height: 180,
			donut: true,
			labelLines: 2,
		})
		expect(cramped.labelLines).toBe(0)
		expect(cramped.outerRadius).toBeGreaterThan(60)

		const wide = pieLayout({
			legend: "right",
			width: 900,
			height: 400,
			donut: false,
			labelLines: 1,
		})
		expect(wide.labelLines).toBe(1)
		expect(wide.innerRadius).toBe(0)
	})
})

describe("pieSliceLabel", () => {
	type Figure = Parameters<typeof pieSliceLabel>[0]

	test.each<[Figure, boolean, string | undefined]>([
		[undefined, true, undefined],
		[undefined, false, "Fabric\n100.0%"],
		["both", false, "Fabric\n5 (100.0%)"],
		["value", true, "5"],
	])(
		"shows the chosen figure, or name and percent when the legend is off (%s, legend %s)",
		(figure, legendShown, expected) => {
			expect(pieSliceLabel(figure, legendShown, parts)).toBe(expected)
		}
	)
})
