import { escapeHtml } from "@/lib/charts/chart-theme"
import { capTooltipRows } from "@/lib/charts/time-series-points"

export type TooltipRow = {
	name: string
	color: string
	value: number
	seriesIndex: number
	/** Shown after the value, in the muted colour. */
	detail?: string
}

type TooltipColors = {
	foreground: string
	muted: string
	border: string
	card: string
}

/** Sorts rows by value, highest first, without touching the input. */
export function sortTooltipRows<T extends { value: number }>(rows: T[]): T[] {
	return [...rows].sort((first, second) => second.value - first.value)
}

/**
 * The tooltip card listing every row, the hovered one emphasised, long lists
 * capped with a "+N more" row and scrolling inside the card.
 *
 * @param title heading above the rows, already escaped HTML; omit for none
 * @param rows rows sorted for display
 * @param highlightedIndex `seriesIndex` of the emphasised row
 * @param formatAmount formats a row's value
 */
export function tooltipHtml(
	title: string | undefined,
	rows: TooltipRow[],
	highlightedIndex: number | undefined,
	formatAmount: (value: number) => string,
	colors: TooltipColors
): string {
	const { foreground, muted, border, card } = colors
	const { shown, hidden } = capTooltipRows(rows, highlightedIndex)
	const body =
		shown
			.map((row) => {
				const highlighted = row.seriesIndex === highlightedIndex
				return (
					`<div style="display:flex;align-items:center;gap:8px;padding:2px 0">` +
					`<span style="width:8px;height:8px;flex-shrink:0;border-radius:50%;background:${row.color}"></span>` +
					`<span style="color:${highlighted ? foreground : muted};font-weight:${highlighted ? 600 : 400};white-space:nowrap;overflow:hidden;text-overflow:ellipsis;min-width:0;max-width:min(420px,60vw)">${escapeHtml(row.name)}</span>` +
					`<span style="margin-left:auto;padding-left:12px;font-weight:${highlighted ? 700 : 500};white-space:nowrap;font-variant-numeric:tabular-nums">${formatAmount(row.value)}</span>` +
					(row.detail === undefined
						? ""
						: `<span style="min-width:44px;text-align:right;color:${muted};white-space:nowrap;font-variant-numeric:tabular-nums">${escapeHtml(row.detail)}</span>`) +
					`</div>`
				)
			})
			.join("") +
		(hidden > 0
			? `<div style="padding:2px 0;color:${muted}">+${hidden} more</div>`
			: "")
	return (
		`<div style="box-sizing:border-box;display:flex;flex-direction:column;min-width:140px;max-width:calc(100vw - 16px);max-height:calc(100vh - 16px);border:1px solid ${border};border-radius:var(--radius-md);background:${card};color:${foreground};padding:8px 10px;font-size:12px;line-height:1.4;box-shadow:0 4px 12px rgba(0,0,0,0.12)">` +
		(title === undefined
			? ""
			: `<div style="flex-shrink:0;margin-bottom:4px;font-weight:500">${title}</div>`) +
		`<div style="min-height:0;overflow-y:auto;overscroll-behavior:contain">${body}</div>` +
		`</div>`
	)
}
