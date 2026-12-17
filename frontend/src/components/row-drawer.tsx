import type { ReactNode } from "react"
import { Button } from "@/components/ui/button"
import {
	Sheet,
	SheetContent,
	SheetHeader,
	SheetTitle,
} from "@/components/ui/sheet"

export type RowDetail = {
	label: string
	value: ReactNode
}

type RowDrawerProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	/** The row's name, such as a server or domain. */
	title: string
	details: readonly RowDetail[]
	/** A row action that scopes the page, such as showing one server; the drawer closes after it. */
	action?: {
		label: string
		onSelect: () => void
	}
}

/** The details of one table row, opened by clicking it. */
export function RowDrawer({
	open,
	onOpenChange,
	title,
	details,
	action,
}: RowDrawerProps) {
	return (
		<Sheet open={open} onOpenChange={onOpenChange}>
			<SheetContent className="data-[side=right]:sm:max-w-md">
				<SheetHeader>
					<SheetTitle>{title}</SheetTitle>
				</SheetHeader>
				<dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-2 px-4 text-sm">
					{details.map((detail) => (
						<div key={detail.label} className="contents">
							<dt className="text-muted-foreground">{detail.label}</dt>
							<dd className="tabular-nums">{detail.value}</dd>
						</div>
					))}
				</dl>
				{action && (
					<div className="px-4">
						<Button
							variant="outline"
							onClick={() => {
								action.onSelect()
								onOpenChange(false)
							}}
						>
							{action.label}
						</Button>
					</div>
				)}
			</SheetContent>
		</Sheet>
	)
}
