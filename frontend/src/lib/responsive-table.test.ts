import { describe, expect, test } from "bun:test"
import { type ResponsiveColumn, cardLayout } from "./responsive-table"

const column = (
	key: string,
	extra: Partial<ResponsiveColumn<unknown>> = {}
): ResponsiveColumn<unknown> => ({
	key,
	header: key,
	cell: () => null,
	...extra,
})

describe("cardLayout", () => {
	test("uses the first column as the title by default", () => {
		const columns = [column("name"), column("kind")]
		const layout = cardLayout(columns)
		expect(layout.title).toBe(columns[0])
		expect(layout.fields).toEqual([columns[1]])
	})

	test("prefers the column marked primary", () => {
		const columns = [column("kind"), column("name", { primary: true })]
		const layout = cardLayout(columns)
		expect(layout.title).toBe(columns[1])
		expect(layout.fields).toEqual([columns[0]])
	})

	test("drops table-only columns from the card", () => {
		const columns = [column("name"), column("id", { tableOnly: true })]
		expect(cardLayout(columns).fields).toEqual([])
	})
})
