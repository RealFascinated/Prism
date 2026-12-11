import {
	type CSSProperties,
	type ReactNode,
	memo,
	useEffect,
	useMemo,
	useRef,
	useState,
} from "react"
import type EditGridModule from "@/components/dashboard-edit-grid"
import type { DashboardPanel } from "@/lib/dashboards"
import type { GridPlacement } from "@/lib/dashboard-draft"
import { gridAreas, guideLineClass } from "@/lib/dashboard-grid-areas"

type EditGridComponent = typeof EditGridModule

let loadedEditGrid: EditGridComponent | undefined
let loadingEditGrid: Promise<EditGridComponent> | undefined

function loadEditGrid(): Promise<EditGridComponent> {
	loadingEditGrid ??= import("@/components/dashboard-edit-grid").then(
		(module) => {
			loadedEditGrid = module.default
			return module.default
		}
	)
	return loadingEditGrid
}

/** Starts downloading the drag and resize grid so entering edit mode does not wait for it. */
export function preloadEditGrid() {
	void loadEditGrid()
}

/** The edit grid once it is downloaded, loading it when editing starts; the plain grid stays on screen until then. */
function useEditGrid(editing: boolean): EditGridComponent | undefined {
	const [EditGrid, setEditGrid] = useState(() => loadedEditGrid)
	useEffect(() => {
		if (editing && !EditGrid) {
			void loadEditGrid().then((component) => setEditGrid(() => component))
		}
	}, [editing, EditGrid])
	return editing ? EditGrid : undefined
}

type DashboardGridProps = {
	panels: DashboardPanel[]
	editing: boolean
	/** True while rows are folded in the editor: hidden panels have no position to edit, so rearranging waits until they are expanded. */
	layoutLocked?: boolean
	onLayoutChange: (placements: GridPlacement[]) => void
	onRowMove: (rowId: string, y: number) => void
	/** Keep it stable between renders: the grid re-renders its panels only when it or the panels change. */
	children: (panel: DashboardPanel) => ReactNode
}

function placementArea(item: { x: number; y: number; w: number; h: number }) {
	return `${item.y + 1} / ${item.x + 1} / span ${item.h} / span ${item.w}`
}

function guideArea(span: { startY: number; endY: number }) {
	return `${span.startY + 1} / 1 / ${span.endY + 1} / -1`
}

type PlainGridProps = {
	panels: DashboardPanel[]
	children: (panel: DashboardPanel) => ReactNode
}

const PlainGrid = memo(function PlainGridView({
	panels,
	children,
}: PlainGridProps) {
	const areas = useMemo(() => gridAreas(panels), [panels])
	return (
		<div className="dashboard-grid-frame">
			<div className="dashboard-grid">
				{areas.guides.wide.map((span, index) => (
					<div
						key={span.rowId}
						aria-hidden
						className="dashboard-grid-guide pointer-events-none relative"
						style={
							{
								"--area-wide": guideArea(span),
								"--area-medium": guideArea(areas.guides.medium[index]),
								"--area-stacked": guideArea(areas.guides.stacked[index]),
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
	)
})

/**
 * The dashboard grid. Placements are saved on a 24-column grid; below 1000px of
 * container width (not viewport, the sidebar takes space) a derived 12-column or
 * single-column layout is shown, which cannot be edited.
 *
 * Viewing uses a plain CSS grid whose breakpoints are container queries, so the
 * server renders every panel at its final position and size with no width
 * measurement and nothing observes the container. Editing swaps in react-grid-layout,
 * loaded on demand; both place panels from the same compacted layouts.
 */
export const DashboardGrid = memo(function GridFrame({
	panels,
	editing,
	layoutLocked = false,
	onLayoutChange,
	onRowMove,
	children,
}: DashboardGridProps) {
	const containerRef = useRef<HTMLDivElement>(null)
	const EditGrid = useEditGrid(editing)
	return (
		<div ref={containerRef} className="flex flex-col gap-4">
			{EditGrid ? (
				<EditGrid
					containerRef={containerRef}
					panels={panels}
					layoutLocked={layoutLocked}
					onLayoutChange={onLayoutChange}
					onRowMove={onRowMove}
				>
					{children}
				</EditGrid>
			) : (
				<PlainGrid panels={panels}>{children}</PlainGrid>
			)}
		</div>
	)
})
