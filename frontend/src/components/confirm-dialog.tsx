import { useMutation } from "@tanstack/react-query"
import { useId, useState, type ReactNode } from "react"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { errorMessage } from "@/lib/api-error"

type ConfirmDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	title: string
	description: ReactNode
	confirmLabel: string
	destructive?: boolean
	/** When set, the confirm button stays disabled until the user types this text. */
	confirmText?: string
	onConfirm: () => Promise<unknown>
}

/** Closes itself when the action succeeds and shows the error inside the dialog when it fails. */
export function ConfirmDialog({
	open,
	onOpenChange,
	title,
	description,
	confirmLabel,
	destructive,
	confirmText,
	onConfirm,
}: ConfirmDialogProps) {
	const confirmInputId = useId()
	const [typed, setTyped] = useState("")
	const mutation = useMutation({
		mutationFn: onConfirm,
		onSuccess: () => onOpenChange(false),
	})

	return (
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					setTyped("")
					mutation.reset()
				}
				onOpenChange(next)
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					<DialogDescription>{description}</DialogDescription>
				</DialogHeader>
				{confirmText && (
					<div className="flex flex-col gap-1.5">
						<Label htmlFor={confirmInputId}>
							Type <span className="font-semibold">{confirmText}</span> to
							confirm
						</Label>
						<Input
							id={confirmInputId}
							autoComplete="off"
							value={typed}
							onChange={(event) => setTyped(event.target.value)}
						/>
					</div>
				)}
				{mutation.error && (
					<FormMessage message={errorMessage(mutation.error)} />
				)}
				<DialogFooter>
					<Button variant="outline" onClick={() => onOpenChange(false)}>
						Cancel
					</Button>
					<Button
						variant={destructive ? "destructive" : "default"}
						disabled={
							mutation.isPending || (!!confirmText && typed !== confirmText)
						}
						onClick={() => mutation.mutate()}
					>
						{mutation.isPending ? "Working…" : confirmLabel}
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	)
}
