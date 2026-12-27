import type { ReactNode } from "react"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import { CopyButton } from "@/components/shared/copy-button"

type SecretRevealDialogProps = {
	title: string
	/** Shown once; the dialog is open only while this is defined. */
	secret: string | undefined
	copyLabel: string
	onClose: () => void
	/** Extra content shown after the secret, such as a setup command. */
	children?: ReactNode
}

export function SecretRevealDialog({
	title,
	secret,
	copyLabel,
	onClose,
	children,
}: SecretRevealDialogProps) {
	return (
		<Dialog
			open={secret !== undefined}
			onOpenChange={(open) => {
				if (!open) {
					onClose()
				}
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					<DialogDescription>
						Copy it now. You cannot see it again.
					</DialogDescription>
				</DialogHeader>
				<div className="flex flex-col gap-3">
					<div className="rounded-md border bg-muted/50 p-3 font-mono text-xs break-all select-all">
						{secret}
					</div>
					<CopyButton text={secret ?? ""} label={copyLabel} />
				</div>
				{children}
				<Alert>
					<AlertTitle>Store it somewhere safe</AlertTitle>
					<AlertDescription>
						If you lose it, revoke it and create a new one.
					</AlertDescription>
				</Alert>
				<DialogFooter>
					<Button onClick={onClose}>I have copied it</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	)
}
