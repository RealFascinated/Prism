import { PencilIcon } from "lucide-react"
import { type ReactNode, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import {
	Popover,
	PopoverContent,
	PopoverTrigger,
} from "@/components/ui/popover"

type RenamePopoverProps = {
	label: string
	current: string
	/** An empty text clears the name. */
	onRename: (name: string) => void
	children: ReactNode
}

/** Wraps a name with a pencil that opens a small input; double-clicking the name opens it too. */
export function RenamePopover({
	label,
	current,
	onRename,
	children,
}: RenamePopoverProps) {
	const [open, setOpen] = useState(false)
	const [draft, setDraft] = useState(current)
	const change = (next: boolean) => {
		if (next) {
			setDraft(current)
		}
		setOpen(next)
	}
	return (
		<Popover open={open} onOpenChange={change}>
			<span
				className="panel-no-drag inline-flex items-center gap-1"
				onDoubleClick={() => change(true)}
			>
				{children}
				<PopoverTrigger
					render={
						<Button
							variant="ghost"
							size="icon-xs"
							className="size-5 max-md:-my-2.5 max-md:size-10"
							aria-label={`Rename ${label}`}
						/>
					}
				>
					<PencilIcon className="size-3" />
				</PopoverTrigger>
			</span>
			<PopoverContent align="start" className="w-64 gap-2 p-2">
				<form
					className="flex gap-2"
					onSubmit={(event) => {
						event.preventDefault()
						onRename(draft.trim())
						setOpen(false)
					}}
				>
					<Input
						autoFocus
						autoComplete="off"
						aria-label={`New name for ${label}`}
						maxLength={64}
						value={draft}
						onChange={(event) => setDraft(event.target.value)}
					/>
					<Button type="submit" size="sm">
						Save
					</Button>
				</form>
			</PopoverContent>
		</Popover>
	)
}
