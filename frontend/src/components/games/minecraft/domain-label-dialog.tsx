import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import { FormDialog } from "@/components/form-dialog"
import { Field, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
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
		<FormDialog
			open
			onOpenChange={onOpenChange}
			title={`Label for ${host}`}
			onSubmit={() => saveMutation.mutate()}
			error={saveMutation.error}
			pending={saveMutation.isPending}
			submitLabel="Save"
			pendingLabel="Saving…"
		>
			<Field>
				<FieldLabel htmlFor="domain-display-name">Name</FieldLabel>
				<Input
					id="domain-display-name"
					maxLength={64}
					value={displayName}
					onChange={(event) => setDisplayName(event.target.value)}
				/>
			</Field>
			<Field>
				<FieldLabel htmlFor="domain-notes">Notes</FieldLabel>
				<Textarea
					id="domain-notes"
					maxLength={2000}
					value={notes}
					onChange={(event) => setNotes(event.target.value)}
				/>
			</Field>
		</FormDialog>
	)
}
