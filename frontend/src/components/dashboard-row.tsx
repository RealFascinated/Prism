import { memo } from "react"
import {
	ChevronDownIcon,
	ChevronRightIcon,
	EllipsisVerticalIcon,
	Trash2Icon,
} from "lucide-react"
import { Hint } from "@/components/hint"
import { Button } from "@/components/ui/button"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import { RenamePopover } from "@/components/rename-popover"
import type { RowPanel } from "@/lib/dashboards"

type DashboardRowProps = {
	row: RowPanel
	collapsed: boolean
	panelCount: number
	/** Handlers take the row id, so one stable set serves every row. */
	onToggle: (rowId: string, collapsed: boolean) => void
	editor?: {
		onRename: (rowId: string, title: string) => void
		onDelete: (rowId: string) => void
		onDeleteWithPanels: (rowId: string) => void
	}
}

/** The section header. Viewing: click to fold the panels below. Editing: a draggable bar with a fold button (saved with the dashboard), rename and delete. */
export const DashboardRow = memo(function RowHeader({
	row,
	collapsed,
	panelCount,
	onToggle,
	editor,
}: DashboardRowProps) {
	const toggle = () => onToggle(row.id, collapsed)
	const Chevron = collapsed ? ChevronRightIcon : ChevronDownIcon
	const count = (
		<span className="shrink-0 text-xs font-normal text-muted-foreground num">
			{panelCount} {panelCount === 1 ? "panel" : "panels"}
		</span>
	)

	if (editor) {
		return (
			<div className="panel-drag-handle relative -mx-5 flex h-full cursor-grab items-center gap-2 active:cursor-grabbing">
				<Button
					variant="ghost"
					size="icon-xs"
					className="panel-no-drag -ml-1 shrink-0 text-muted-foreground"
					aria-expanded={!collapsed}
					aria-label={`${collapsed ? "Expand" : "Collapse"} row ${row.title}`}
					onClick={toggle}
				>
					<Chevron />
				</Button>
				<RenamePopover
					label={row.title}
					current={row.title}
					onRename={(title) => {
						if (title !== "") {
							editor.onRename(row.id, title)
						}
					}}
				>
					<Hint content={row.title}>
						<h2 className="truncate text-sm leading-none font-medium">
							{row.title}
						</h2>
					</Hint>
				</RenamePopover>
				{collapsed && count}
				<DropdownMenu>
					<DropdownMenuTrigger
						render={
							<Button
								variant="ghost"
								size="icon-xs"
								className="panel-no-drag ml-auto max-md:size-10"
								aria-label={`Row actions for ${row.title}`}
							/>
						}
					>
						<EllipsisVerticalIcon />
					</DropdownMenuTrigger>
					<DropdownMenuContent align="end">
						<DropdownMenuItem onClick={() => editor.onDelete(row.id)}>
							<Trash2Icon />
							Delete row
						</DropdownMenuItem>
						<DropdownMenuItem
							variant="destructive"
							onClick={() => editor.onDeleteWithPanels(row.id)}
						>
							<Trash2Icon />
							Delete row and panels
						</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
			</div>
		)
	}

	return (
		<div className="-ml-5 flex h-full min-w-0 items-center @[600px]:-mr-5">
			<button
				type="button"
				aria-expanded={!collapsed}
				onClick={toggle}
				className="group flex max-w-full min-w-0 cursor-pointer items-center gap-2 rounded-md text-left focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none max-md:min-h-10"
			>
				<Chevron className="size-4 shrink-0 text-muted-foreground transition-colors group-hover:text-foreground" />
				<h2 className="truncate text-sm leading-none font-medium text-foreground/90 transition-colors group-hover:text-foreground">
					{row.title}
				</h2>
				{collapsed && count}
			</button>
		</div>
	)
})
