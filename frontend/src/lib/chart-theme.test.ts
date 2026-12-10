import { describe, expect, test } from "bun:test"
import type { ECharts } from "echarts/core"
import { bindLegendStrikethrough, strikeThrough } from "./chart-theme"

describe("strikeThrough", () => {
	test("overlays every character", () => {
		expect(strikeThrough("ab")).toBe("a\u0336b\u0336")
		expect(strikeThrough("")).toBe("")
	})
})

describe("bindLegendStrikethrough", () => {
	test("strikes only deselected legend names", () => {
		let handler: (params: unknown) => void = () => {}
		let option: { legend: { formatter: (name: string) => string } } | undefined
		bindLegendStrikethrough({
			on: (_eventName: string, listener: (params: unknown) => void) => {
				handler = listener
			},
			setOption: (next: unknown) => {
				option = next as typeof option
			},
		} as unknown as ECharts)
		handler({ selected: { query: false, other: true } })
		expect(option?.legend.formatter("query")).toBe(strikeThrough("query"))
		expect(option?.legend.formatter("other")).toBe("other")
	})
})
