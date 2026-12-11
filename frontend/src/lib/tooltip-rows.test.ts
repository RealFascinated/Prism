import { describe, expect, test } from "bun:test"
import { sortTooltipRows, tooltipHtml, type TooltipRow } from "./tooltip-rows"

const colors = {
	foreground: "#fff",
	muted: "#999",
	border: "#333",
	card: "#111",
}
const format = (value: number) => `v${value}`

function rowsOf(count: number): TooltipRow[] {
	return Array.from({ length: count }, (_, index) => ({
		name: `slice-${index}`,
		color: "red",
		value: count - index,
		seriesIndex: index,
	}))
}

describe("sortTooltipRows", () => {
	test("orders by value descending without mutating the input", () => {
		const input = [{ value: 1 }, { value: 3 }, { value: 2 }]
		expect(sortTooltipRows(input).map((row) => row.value)).toEqual([3, 2, 1])
		expect(input.map((row) => row.value)).toEqual([1, 3, 2])
	})
})

describe("tooltipHtml", () => {
	test("lists every row with name, value and detail", () => {
		const html = tooltipHtml(
			undefined,
			[
				{ name: "a", color: "red", value: 3, seriesIndex: 0, detail: "75.0%" },
				{ name: "b", color: "blue", value: 1, seriesIndex: 1, detail: "25.0%" },
			],
			undefined,
			format,
			colors
		)
		expect(html).toContain(">a<")
		expect(html).toContain(">b<")
		expect(html).toContain("v3")
		expect(html).toContain("75.0%")
		expect(html).toContain("25.0%")
		expect(html).not.toContain("more")
	})

	test("emphasises only the highlighted row", () => {
		const html = tooltipHtml(undefined, rowsOf(3), 1, format, colors)
		expect(html.match(/font-weight:700/g)).toHaveLength(1)
		expect(html).toContain("font-weight:600")
	})

	test("caps long lists and keeps the highlighted row visible", () => {
		const html = tooltipHtml(undefined, rowsOf(20), 18, format, colors)
		expect(html).toContain("+5 more")
		expect(html).toContain(">slice-18<")
		expect(html).not.toContain(">slice-19<")
		expect(html).not.toContain(">slice-14<")
	})

	test("escapes names and renders the title only when given", () => {
		const rows = [{ name: "<b>x</b>", color: "red", value: 1, seriesIndex: 0 }]
		expect(tooltipHtml("T", rows, 0, format, colors)).toContain(
			"margin-bottom:4px"
		)
		const html = tooltipHtml(undefined, rows, 0, format, colors)
		expect(html).not.toContain("<b>x</b>")
		expect(html).not.toContain("margin-bottom:4px")
	})
})
