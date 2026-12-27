import { describe, expect, test } from "bun:test"
import { tooltipHtml, type TooltipRow } from "@/lib/charts/tooltip-rows"

const colors = {
	foreground: "#fff",
	muted: "#999",
	border: "#333",
	card: "#111",
}
const format = (value: number) => `v${value}`

describe("tooltipHtml", () => {
	test("escapes names, since event names are user data", () => {
		const rows: TooltipRow[] = [
			{ name: "<b>x</b>", color: "red", value: 1, seriesIndex: 0 },
		]
		const html = tooltipHtml(undefined, rows, 0, format, colors)
		expect(html).not.toContain("<b>x</b>")
	})
})
