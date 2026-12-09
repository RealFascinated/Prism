import { RecoveryCodes } from "@/components/security/recovery-codes"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"

type RecoveryCodesDialogProps = {
	codes: string[] | undefined
	title: string
	onDone: () => void
}

/** Cannot be dismissed any other way, so the codes are not lost before they are saved. */
export function RecoveryCodesDialog({
	codes,
	title,
	onDone,
}: RecoveryCodesDialogProps) {
	return (
		<Dialog open={!!codes} disablePointerDismissal>
			<DialogContent showCloseButton={false}>
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					<DialogDescription>
						Each code works once. They won't be shown again.
					</DialogDescription>
				</DialogHeader>
				{codes && <RecoveryCodes codes={codes} />}
				<DialogFooter>
					<Button onClick={onDone}>I've saved these</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	)
}
