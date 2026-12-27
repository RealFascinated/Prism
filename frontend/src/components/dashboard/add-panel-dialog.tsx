import { PanelTypePicker } from "@/components/panel-editor/panel-type-picker"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import type { PanelType } from "@/lib/dashboard/dashboards"

type AddPanelDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	onChoose: (type: PanelType) => void
}

export function AddPanelDialog({
	open,
	onOpenChange,
	onChoose,
}: AddPanelDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent className="sm:max-w-xl">
				<DialogHeader>
					<DialogTitle>Add panel</DialogTitle>
					<DialogDescription>Pick what the panel shows.</DialogDescription>
				</DialogHeader>
				<PanelTypePicker value={null} onValueChange={onChoose} />
			</DialogContent>
		</Dialog>
	)
}
