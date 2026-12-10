import ReactGridLayout, {
	type Layout,
	useContainerWidth,
	verticalCompactor,
} from "react-grid-layout"
import "react-grid-layout/css/styles.css"
import { type CSSProperties, type ReactNode, useMemo } from "react"
import {
	type DashboardPanel,
	gridColumns,
	gridGap as gap,
	gridRowHeight as rowHeight,
	isRow,
	minSizeOf,
} from "@/lib/dashboards"
import { type RowGuideSpan, rowGuideSpans } from "@/lib/dashboard-rows"
import type { GridPlacement } from "@/lib/dashboard-draft"
import { reflowLayout, stackedColumns } from "@/lib/dashboard-responsive"

const guideIndent = 20
const wideBreakpoint = 1000
const mediumBreakpoint = 600
const mediumColumns = gridColumns / 2

type DashboardGridProps = {
	panels: DashboardPanel[]
	editing: boolean
	/** True while rows are folded in the editor: hidden panels have no position to edit, so rearranging waits until they are expanded. */
	layoutLocked?: boolean
	onLayoutChange: (placements: GridPlacement[]) => void
	onRowMove: (rowId: string, y: number) => void
	children: (panel: DashboardPanel) => ReactNode
}

/** Display-only layout for a narrower grid; never written back to the dashboard. */
function narrowLayout(panels: DashboardPanel[], columns: number): Layout {
	const placements = reflowLayout(panels, columns)
	return panels.map((panel) => ({
		i: panel.id,
		...placements[panel.id],
		minW: placements[panel.id].w,
		minH: minSizeOf(panel).h,
	}))
}

function wideLayout(panels: DashboardPanel[]): Layout {
	return panels.map((panel) => {
		const min = minSizeOf(panel)
		return {
			i: panel.id,
			...panel.grid,
			minW: min.w,
			minH: min.h,
			isResizable: !isRow(panel),
		}
	})
}

function compactedLayout(layout: Layout, columns: number) {
	return Object.fromEntries(
		verticalCompactor
			.compact(layout, columns)
			.map((item) => [item.i, item] as const)
	)
}

function placementArea(item: { x: number; y: number; w: number; h: number }) {
	return `${item.y + 1} / ${item.x + 1} / span ${item.h} / span ${item.w}`
}

/** A plain 1px line under the header's chevron; the panels are indented to its right by the grid's side padding (1.25rem, also `.dashboard-grid` in styles.css). */
const guideLineClass = "absolute inset-y-0 w-px bg-border"

function guideArea(span: RowGuideSpan) {
	return `${span.startY + 1} / 1 / ${span.endY + 1} / -1`
}

/**
 * The dashboard grid. Placements are saved on a 24-column grid; below 1000px of
 * container width (not viewport, the sidebar takes space) a derived 12-column or
 * single-column layout is shown, which cannot be edited.
 *
 * Viewing uses a plain CSS grid whose breakpoints are container queries, so the
 * server renders every panel at its final position and size with no width
 * measurement. Editing switches to react-grid-layout once the width is measured;
 * both place panels from the same compacted layouts.
 */
export function DashboardGrid({
	panels,
	editing,
	layoutLocked = false,
	onLayoutChange,
	onRowMove,
	children,
}: DashboardGridProps) {
	const { width, containerRef, mounted } = useContainerWidth()

	const wide = width >= wideBreakpoint
	const columns = wide
		? gridColumns
		: width >= mediumBreakpoint
			? mediumColumns
			: stackedColumns
	const layout: Layout = useMemo(
		() => (wide ? wideLayout(panels) : narrowLayout(panels, columns)),
		[panels, wide, columns]
	)
	const areas = useMemo(
		() => ({
			wide: compactedLayout(
				panels.map((panel) => ({ i: panel.id, ...panel.grid })),
				gridColumns
			),
			medium: reflowLayout(panels, mediumColumns),
			stacked: reflowLayout(panels, stackedColumns),
		}),
		[panels]
	)

	/** Placements reach the draft once, when a drag or resize ends, never per pointer move. */
	const commitPlacements = (next: Layout) => {
		if (wide && !layoutLocked) {
			onLayoutChange(next.map(({ i, x, y, w, h }) => ({ id: i, x, y, w, h })))
		}
	}

	const guides = useMemo(
		() => ({
			wide: rowGuideSpans(panels, (id) => areas.wide[id]),
			medium: rowGuideSpans(panels, (id) => areas.medium[id]),
			stacked: rowGuideSpans(panels, (id) => areas.stacked[id]),
		}),
		[panels, areas]
	)

	return (
		<div ref={containerRef} className="flex flex-col gap-4">
			{mounted && editing && wide && layoutLocked && (
				<p className="text-sm text-muted-foreground">
					Expand every row to move or resize panels.
				</p>
			)}
			{mounted && editing && !wide && (
				<p className="text-sm text-muted-foreground">
					Widen the window to edit the layout.
				</p>
			)}
			{!(mounted && editing) && (
				<div className="dashboard-grid-frame">
					<div className="dashboard-grid">
						{guides.wide.map((span, index) => (
							<div
								key={span.rowId}
								aria-hidden
								className="dashboard-grid-guide pointer-events-none relative"
								style={
									{
										"--area-wide": guideArea(span),
										"--area-medium": guideArea(guides.medium[index]),
										"--area-stacked": guideArea(guides.stacked[index]),
									} as CSSProperties
								}
							>
								<span className={`${guideLineClass} -left-3`} />
							</div>
						))}
						{panels.map((panel) => (
							<div
								key={panel.id}
								style={
									{
										"--area-wide": placementArea(areas.wide[panel.id]),
										"--area-medium": placementArea(areas.medium[panel.id]),
										"--area-stacked": placementArea(areas.stacked[panel.id]),
									} as CSSProperties
								}
							>
								{children(panel)}
							</div>
						))}
					</div>
				</div>
			)}
			{mounted && editing && (
				<div className="relative px-5">
					{(wide
						? guides.wide
						: columns === stackedColumns
							? guides.stacked
							: guides.medium
					).map((span) => (
						<span
							key={span.rowId}
							aria-hidden
							className={`${guideLineClass} pointer-events-none inset-y-auto left-2`}
							style={{
								top: span.startY * (rowHeight + gap),
								height: (span.endY - span.startY) * (rowHeight + gap) - gap,
							}}
						/>
					))}
					<ReactGridLayout
						width={width - 2 * guideIndent}
						layout={layout}
						gridConfig={{
							cols: columns,
							rowHeight,
							margin: [gap, gap],
							containerPadding: [0, 0],
						}}
						dragConfig={{
							enabled: wide && !layoutLocked,
							handle: ".panel-drag-handle",
							cancel: ".panel-no-drag",
						}}
						resizeConfig={{
							enabled: wide && !layoutLocked,
							handles: ["se", "e", "s"],
						}}
						compactor={verticalCompactor}
						onDragStop={(next, oldItem, newItem) => {
							const moved = panels.find((panel) => panel.id === newItem?.i)
							if (
								newItem &&
								moved &&
								isRow(moved) &&
								newItem.y !== oldItem?.y
							) {
								onRowMove(moved.id, newItem.y)
							} else {
								commitPlacements(next)
							}
						}}
						onResizeStop={commitPlacements}
					>
						{panels.map((panel) => (
							<div key={panel.id} className="min-w-0">
								{children(panel)}
							</div>
						))}
					</ReactGridLayout>
				</div>
			)}
		</div>
	)
}
