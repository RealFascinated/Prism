import { EllipsisVerticalIcon } from "lucide-react"
import type { MouseEvent, ReactNode } from "react"
import { Button } from "@/components/ui/button"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"

type RowMenuProps = {
	/** Accessible name of the menu button, e.g. "Actions for Survival". */
	label: string
	/** `DropdownMenuItem`s for one row. */
	children: ReactNode
}

/**
 * The "⋮" menu that holds one row's actions. Clicks on the button and on its items stop at the menu,
 * so a clickable row does not also open when an action is picked.
 *
 * @param props the accessible label and the menu items
 */
export function RowMenu({ label, children }: RowMenuProps) {
	const stopPropagation = (event: MouseEvent) => event.stopPropagation()
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button
						variant="ghost"
						size="icon"
						className="max-md:size-10"
						aria-label={label}
						onClick={stopPropagation}
					/>
				}
			>
				<EllipsisVerticalIcon />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end" onClick={stopPropagation}>
				{children}
			</DropdownMenuContent>
		</DropdownMenu>
	)
}
