import type { ReactNode } from "react"

export type ResponsiveColumn<TRow> = {
	key: string
	header: string
	cell: (row: TRow) => ReactNode
	/** Becomes the card heading below `md`. Defaults to the first column. */
	primary?: boolean
	/** Left out of the stacked card, for columns that only make sense in a grid. */
	tableOnly?: boolean
	align?: "right"
	className?: string
}

/** Splits columns into the card heading and the labelled fields shown beneath it. */
export function cardLayout<TRow>(columns: ResponsiveColumn<TRow>[]) {
	const title = columns.find((column) => column.primary) ?? columns[0]
	const fields = columns.filter(
		(column) => column !== title && !column.tableOnly
	)
	return { title, fields }
}
