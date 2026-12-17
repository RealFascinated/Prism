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
	test("uses the first column as the title by default, or the column marked primary", () => {
		const columns = [column("name"), column("kind")]
		const layout = cardLayout(columns)
		expect(layout.title).toBe(columns[0])
		expect(layout.fields).toEqual([columns[1]])

		const primary = [column("kind"), column("name", { primary: true })]
		const primaryLayout = cardLayout(primary)
		expect(primaryLayout.title).toBe(primary[1])
		expect(primaryLayout.fields).toEqual([primary[0]])
	})

	test("drops table-only columns from the card", () => {
		const columns = [column("name"), column("id", { tableOnly: true })]
		expect(cardLayout(columns).fields).toEqual([])
	})
})
