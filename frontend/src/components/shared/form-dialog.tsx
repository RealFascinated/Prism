import type { FormEvent, ReactNode } from "react"
import { FormMessage } from "@/components/shared/form-message"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import { FieldGroup } from "@/components/ui/field"
import { errorMessage } from "@/lib/http/api-error"

type FormDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	/** Clears the form and its request when the dialog closes, so it reopens empty. */
	onClose?: () => void
	title: ReactNode
	description?: ReactNode
	/** Called with the submit event after the browser's own submit is prevented. */
	onSubmit: (event: FormEvent<HTMLFormElement>) => unknown
	/** The failure to show above the footer, if any. */
	error?: unknown
	pending: boolean
	submitLabel: string
	/** The submit button's text while the request runs, such as "Saving…". */
	pendingLabel: string
	submitDisabled?: boolean
	destructive?: boolean
	children: ReactNode
}

/**
 * The dialog every form in the app opens in: title and description, the fields, the request's
 * error, then Cancel and submit. Closing the dialog runs `onClose` before `onOpenChange`.
 *
 * @param props.children the form's fields
 */
export function FormDialog({
	open,
	onOpenChange,
	onClose,
	title,
	description,
	onSubmit,
	error,
	pending,
	submitLabel,
	pendingLabel,
	submitDisabled = false,
	destructive = false,
	children,
}: FormDialogProps) {
	return (
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					onClose?.()
				}
				onOpenChange(next)
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					{description && <DialogDescription>{description}</DialogDescription>}
				</DialogHeader>
				<form
					noValidate
					onSubmit={(event) => {
						event.preventDefault()
						void onSubmit(event)
					}}
				>
					<FieldGroup>
						{children}
						{error ? <FormMessage message={errorMessage(error)} /> : null}
					</FieldGroup>
					<DialogFooter className="mt-4">
						<Button
							type="button"
							variant="outline"
							onClick={() => {
								onClose?.()
								onOpenChange(false)
							}}
						>
							Cancel
						</Button>
						<Button
							type="submit"
							variant={destructive ? "destructive" : "default"}
							disabled={pending || submitDisabled}
						>
							{pending ? pendingLabel : submitLabel}
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	)
}
