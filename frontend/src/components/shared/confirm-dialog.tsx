import { useMutation } from "@tanstack/react-query"
import { useEffect, useId, useRef, useState, type ReactNode } from "react"
import { FormDialog } from "@/components/shared/form-dialog"
import { Field, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"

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
	const content = { title, description, confirmLabel, confirmText, destructive }
	const lastOpenContent = useRef(content)
	useEffect(() => {
		if (open) {
			lastOpenContent.current = content
		}
	})
	// Callers clear the state behind the dialog on close; the exit animation keeps showing what was open.
	const shown = open ? content : lastOpenContent.current

	return (
		<FormDialog
			open={open}
			onOpenChange={onOpenChange}
			onClose={() => {
				setTyped("")
				mutation.reset()
			}}
			title={shown.title}
			description={shown.description}
			onSubmit={() => mutation.mutate()}
			error={mutation.error}
			pending={mutation.isPending}
			submitLabel={shown.confirmLabel}
			pendingLabel="Working…"
			submitDisabled={!!shown.confirmText && typed !== shown.confirmText}
			destructive={shown.destructive}
		>
			{shown.confirmText && (
				<Field>
					<FieldLabel htmlFor={confirmInputId}>
						Type <span className="font-semibold">{shown.confirmText}</span> to
						confirm
					</FieldLabel>
					<Input
						id={confirmInputId}
						autoComplete="off"
						value={typed}
						onChange={(event) => setTyped(event.target.value)}
					/>
				</Field>
			)}
		</FormDialog>
	)
}
