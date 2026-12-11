import ReactGridLayout, {
	type Layout,
	verticalCompactor,
} from "react-grid-layout"
import "react-grid-layout/css/styles.css"
import {
	type ReactNode,
	type RefObject,
	useCallback,
	useEffect,
	useMemo,
	useState,
} from "react"
import {
	type DashboardPanel,
	gridColumns,
	gridGap as gap,
	gridRowHeight as rowHeight,
	isRow,
	minSizeOf,
} from "@/lib/dashboards"
import type { GridPlacement } from "@/lib/dashboard-draft"
import {
	gridAreas,
	guideLineClass,
	mediumColumns,
} from "@/lib/dashboard-grid-areas"
import { reflowLayout, stackedColumns } from "@/lib/dashboard-responsive"

const guideIndent = 20
const wideBreakpoint = 1000
const mediumBreakpoint = 600

type EditGridProps = {
	containerRef: RefObject<HTMLElement | null>
	panels: DashboardPanel[]
	layoutLocked: boolean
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

/** Width of the container, measured on mount so the first render already uses it. */
function useContainerWidth(containerRef: RefObject<HTMLElement | null>) {
	const [width, setWidth] = useState(() =>
		Math.round(containerRef.current?.clientWidth ?? 0)
	)
	useEffect(() => {
		const container = containerRef.current
		if (!container) {
			return
		}
		let frame: number | null = null
		const observer = new ResizeObserver((entries) => {
			const next = Math.round(entries[0].contentRect.width)
			if (frame !== null) {
				cancelAnimationFrame(frame)
			}
			frame = requestAnimationFrame(() => {
				setWidth((previous) => (previous === next ? previous : next))
				frame = null
			})
		})
		observer.observe(container)
		return () => {
			observer.disconnect()
			if (frame !== null) {
				cancelAnimationFrame(frame)
			}
		}
	}, [containerRef])
	return width
}

const resizeHandles: ("se" | "e" | "s")[] = ["se", "e", "s"]

/**
 * The editing grid: drag and resize through react-grid-layout, which is why it is loaded
 * only when editing starts. The panel elements are cached, so a drag or a width change
 * moves them without rendering their contents again.
 */
export default function EditGrid({
	containerRef,
	panels,
	layoutLocked,
	onLayoutChange,
	onRowMove,
	children,
}: EditGridProps) {
	const width = useContainerWidth(containerRef)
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
	const guides = useMemo(() => {
		const { guides: spans } = gridAreas(panels)
		return wide
			? spans.wide
			: columns === stackedColumns
				? spans.stacked
				: spans.medium
	}, [panels, wide, columns])
	const items = useMemo(
		() =>
			panels.map((panel) => (
				<div key={panel.id} className="min-w-0">
					{children(panel)}
				</div>
			)),
		[panels, children]
	)
	const interactive = wide && !layoutLocked
	const gridConfig = useMemo(
		() => ({
			cols: columns,
			rowHeight,
			margin: [gap, gap] as [number, number],
			containerPadding: [0, 0] as [number, number],
		}),
		[columns]
	)
	const dragConfig = useMemo(
		() => ({
			enabled: interactive,
			handle: ".panel-drag-handle",
			cancel: ".panel-no-drag",
		}),
		[interactive]
	)
	const resizeConfig = useMemo(
		() => ({ enabled: interactive, handles: resizeHandles }),
		[interactive]
	)

	/** Placements reach the draft once, when a drag or resize ends, never per pointer move. */
	const commitPlacements = useCallback(
		(next: Layout) => {
			if (interactive) {
				onLayoutChange(next.map(({ i, x, y, w, h }) => ({ id: i, x, y, w, h })))
			}
		},
		[interactive, onLayoutChange]
	)
	const handleDragStop = useCallback(
		(
			next: Layout,
			oldItem: { y: number } | null,
			newItem: { i: string; y: number } | null
		) => {
			const moved = panels.find((panel) => panel.id === newItem?.i)
			if (newItem && moved && isRow(moved) && newItem.y !== oldItem?.y) {
				onRowMove(moved.id, newItem.y)
			} else {
				commitPlacements(next)
			}
		},
		[panels, onRowMove, commitPlacements]
	)

	return (
		<>
			{wide && layoutLocked && (
				<p className="text-sm text-muted-foreground">
					Expand every row to move or resize panels.
				</p>
			)}
			{!wide && (
				<p className="text-sm text-muted-foreground">
					Widen the window to edit the layout.
				</p>
			)}
			<div className="relative px-5">
				{guides.map((span) => (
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
					gridConfig={gridConfig}
					dragConfig={dragConfig}
					resizeConfig={resizeConfig}
					compactor={verticalCompactor}
					onDragStop={handleDragStop}
					onResizeStop={commitPlacements}
				>
					{items}
				</ReactGridLayout>
			</div>
		</>
	)
}
