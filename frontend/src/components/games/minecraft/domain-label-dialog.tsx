import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { Textarea } from "@/components/ui/textarea"
import { errorMessage } from "@/lib/api-error"
import {
	createMinecraftDomain,
	type MinecraftDomain,
	updateMinecraftDomain,
} from "@/lib/queries/domains"

type DomainLabelDialogProps = {
	projectId: string
	/** The host the label names; the dialog creates the domain record when none exists yet. */
	host: string
	/** The domain already registered for the host, if any. */
	domain: MinecraftDomain | undefined
	onOpenChange: (open: boolean) => void
}

/**
 * Edits the display name and notes of a join domain. The dialog is keyed by host by its parent, so
 * its fields start from the domain it opens with.
 *
 * @param props the project, the host and its registered domain, if any
 */
export function DomainLabelDialog({
	projectId,
	host,
	domain,
	onOpenChange,
}: DomainLabelDialogProps) {
	const queryClient = useQueryClient()
	const [displayName, setDisplayName] = useState(domain?.display_name ?? "")
	const [notes, setNotes] = useState(domain?.notes ?? "")
	const saveMutation = useMutation({
		mutationFn: () => {
			const fields = {
				display_name: displayName.trim(),
				notes: notes.trim(),
			}
			if (domain?.id !== undefined && domain.revision !== undefined) {
				return updateMinecraftDomain(queryClient, projectId, domain.id, {
					expected_revision: domain.revision,
					...fields,
				})
			}
			return createMinecraftDomain(queryClient, projectId, { host, ...fields })
		},
		onSuccess: () => onOpenChange(false),
	})

	return (
		<Dialog open onOpenChange={onOpenChange}>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Label for {host}</DialogTitle>
				</DialogHeader>
				<form
					className="flex flex-col gap-4"
					onSubmit={(event) => {
						event.preventDefault()
						saveMutation.mutate()
					}}
				>
					<div className="flex flex-col gap-2">
						<Label htmlFor="domain-display-name">Name</Label>
						<Input
							id="domain-display-name"
							maxLength={64}
							value={displayName}
							onChange={(event) => setDisplayName(event.target.value)}
						/>
					</div>
					<div className="flex flex-col gap-2">
						<Label htmlFor="domain-notes">Notes</Label>
						<Textarea
							id="domain-notes"
							maxLength={2000}
							value={notes}
							onChange={(event) => setNotes(event.target.value)}
						/>
					</div>
					{saveMutation.error && (
						<p role="alert" className="text-sm text-destructive">
							{errorMessage(saveMutation.error)}
						</p>
					)}
					<DialogFooter>
						<Button
							type="button"
							variant="outline"
							onClick={() => onOpenChange(false)}
						>
							Cancel
						</Button>
						<Button type="submit" disabled={saveMutation.isPending}>
							Save
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	)
}
