import {
	type DashboardPanel,
	type DataPanel,
	isRow,
	type RowPanel,
} from "./dashboards"

type RowSection = { row: RowPanel; panels: DataPanel[] }

type PanelSections = {
	/** Data panels above the first row; they have no header and cannot be collapsed. */
	leading: DataPanel[]
	rows: RowSection[]
}

/** Reading order: top to bottom, then left to right; a row comes before panels on its own line. */
export function inReadingOrder(panels: DashboardPanel[]) {
	return [...panels].sort(
		(a, b) =>
			a.grid.y - b.grid.y ||
			Number(isRow(b)) - Number(isRow(a)) ||
			a.grid.x - b.grid.x
	)
}

/** Splits the panels into the part above the first row and one section per row, each in reading order. */
export function groupIntoSections(panels: DashboardPanel[]): PanelSections {
	const leading: DataPanel[] = []
	const rows: RowSection[] = []
	for (const panel of inReadingOrder(panels)) {
		if (isRow(panel)) {
			rows.push({ row: panel, panels: [] })
		} else if (rows.length === 0) {
			leading.push(panel)
		} else {
			rows[rows.length - 1].panels.push(panel)
		}
	}
	return { leading, rows }
}

export type RowGuideSpan = { rowId: string; startY: number; endY: number }

/**
 * The vertical extent of each open row's members, in grid rows: from the line
 * under the header to the bottom of the last member. Membership follows the
 * saved order; `placementOf` supplies the y and h to measure with, so a
 * narrower derived layout gets its own spans. Rows without members get none.
 */
export function rowGuideSpans(
	panels: DashboardPanel[],
	placementOf: (panelId: string) => { y: number; h: number }
): RowGuideSpan[] {
	return groupIntoSections(panels).rows.flatMap(({ row, panels: members }) => {
		if (members.length === 0) {
			return []
		}
		const header = placementOf(row.id)
		const endY = Math.max(
			...members.map((member) => {
				const placement = placementOf(member.id)
				return placement.y + placement.h
			})
		)
		return [{ rowId: row.id, startY: header.y + header.h, endY }]
	})
}

/** The data panels that belong to a row; empty when the id is not a row. */
export function rowMembers(panels: DashboardPanel[], rowId: string) {
	return (
		groupIntoSections(panels).rows.find((section) => section.row.id === rowId)
			?.panels ?? []
	)
}

export function savedCollapsedRows(panels: DashboardPanel[]): Set<string> {
	return new Set(
		panels.filter(isRow).flatMap((row) => (row.collapsed ? [row.id] : []))
	)
}

/** The rows shown collapsed right now: the saved state flipped for every row the viewer toggled. */
export function effectiveCollapsedRows(
	panels: DashboardPanel[],
	toggledRowIds: ReadonlySet<string>
): Set<string> {
	return new Set(
		panels
			.filter(isRow)
			.filter((row) => row.collapsed !== toggledRowIds.has(row.id))
			.map((row) => row.id)
	)
}

/** The panels with every row's `collapsed` set from the given set; unchanged panels keep their identity. */
export function withCollapsedRows(
	panels: DashboardPanel[],
	collapsedRowIds: ReadonlySet<string>
): DashboardPanel[] {
	return panels.map((panel) => {
		if (!isRow(panel)) {
			return panel
		}
		const collapsed = collapsedRowIds.has(panel.id)
		return panel.collapsed === collapsed ? panel : { ...panel, collapsed }
	})
}

/**
 * The panels to show when the given rows are collapsed: rows stay, their
 * members are dropped and everything below moves up by the space the members
 * took, so no gap is left.
 */
export function displayPanels(
	panels: DashboardPanel[],
	collapsedRowIds: ReadonlySet<string>
): DashboardPanel[] {
	const ordered = inReadingOrder(panels)
	const rowIndexes = ordered.flatMap((panel, index) =>
		isRow(panel) ? [index] : []
	)
	const hidden = new Set<string>()
	const removals: { fromY: number; height: number }[] = []
	for (const [position, index] of rowIndexes.entries()) {
		const row = ordered[index]
		if (!collapsedRowIds.has(row.id)) {
			continue
		}
		const nextIndex = rowIndexes[position + 1] ?? ordered.length
		const members = ordered.slice(index + 1, nextIndex)
		if (members.length === 0) {
			continue
		}
		for (const member of members) {
			hidden.add(member.id)
		}
		const sectionEnd =
			nextIndex < ordered.length
				? ordered[nextIndex].grid.y
				: Math.max(...members.map((member) => member.grid.y + member.grid.h))
		removals.push({
			fromY: sectionEnd,
			height: sectionEnd - (row.grid.y + row.grid.h),
		})
	}
	return ordered
		.filter((panel) => !hidden.has(panel.id))
		.map((panel) => {
			const shift = removals
				.filter((removal) => panel.grid.y >= removal.fromY)
				.reduce((total, removal) => total + removal.height, 0)
			return shift === 0 ? panel : withY(panel, panel.grid.y - shift)
		})
}

/** The panels whose queries should run: everything except the members of collapsed rows. */
export function visibleDataPanels(
	panels: DashboardPanel[],
	collapsedRowIds: ReadonlySet<string>
): DataPanel[] {
	return displayPanels(panels, collapsedRowIds).filter((panel) => !isRow(panel))
}

/** Grid rows that fit above the fold of a typical desktop window (2rem rows with a 1rem gap, 48px each). */
const firstScreenRows = 20

/** The panels shown without scrolling, the only ones worth loading before the page is interactive. */
export function firstScreenDataPanels(
	panels: DashboardPanel[],
	collapsedRowIds: ReadonlySet<string>
): DataPanel[] {
	return visibleDataPanels(panels, collapsedRowIds).filter(
		(panel) => panel.grid.y < firstScreenRows
	)
}

/**
 * Moves a row together with its member panels so the row lands at `targetY`,
 * a position measured in the layout as it was before the move. Dropping the
 * row inside its own block leaves it where it is. Panels below the insertion
 * point make room for the block.
 */
export function moveRowBlock(
	panels: DashboardPanel[],
	rowId: string,
	targetY: number
): DashboardPanel[] {
	const section = groupIntoSections(panels).rows.find(
		(candidate) => candidate.row.id === rowId
	)
	if (!section) {
		return panels
	}
	const { row } = section
	const memberIds = new Set(section.panels.map((member) => member.id))
	const blockEnd = Math.max(
		row.grid.y + row.grid.h,
		...section.panels.map((member) => member.grid.y + member.grid.h)
	)
	const blockHeight = blockEnd - row.grid.y
	const insertY =
		targetY >= blockEnd ? targetY - blockHeight : Math.min(targetY, row.grid.y)
	return panels.map((panel) => {
		if (panel.id === rowId || memberIds.has(panel.id)) {
			return withY(panel, insertY + (panel.grid.y - row.grid.y))
		}
		const closedY =
			panel.grid.y >= blockEnd ? panel.grid.y - blockHeight : panel.grid.y
		return withY(panel, closedY >= insertY ? closedY + blockHeight : closedY)
	})
}

function withY<TPanel extends DashboardPanel>(panel: TPanel, y: number): TPanel {
	if (panel.grid.y === y) {
		return panel
	}
	return { ...panel, grid: { ...panel.grid, y } }
}
