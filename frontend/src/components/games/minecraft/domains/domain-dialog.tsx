import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { FormDialog } from "@/components/shared/form-dialog"
import { Field, FieldError, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { invalidDomainMessage } from "@/lib/http/api-error"
import {
	buildDomainRequest,
	buildDomainUpdateRequest,
	type DomainFormValues,
	isDomainHostValid,
	normalizeDomainHost,
} from "@/lib/games/domain-form"
import {
	createMinecraftDomain,
	deleteMinecraftDomain,
	type MinecraftDomain,
	updateMinecraftDomain,
} from "@/lib/queries/servers/domains"

type DomainDialogProps = {
	projectId: string
	/** The domain being edited; left out when adding one. */
	domain?: MinecraftDomain
	/** The host an add starts with, so an unlisted host in the table can be adopted. */
	initialHost?: string
	onOpenChange: (open: boolean) => void
}

/**
 * Adds a join domain or edits one. The host is checked for its shape before the request; the backend
 * decides the rest and its refusals show in the dialog.
 *
 * @param props the project, the domain being edited if any, the host an add starts with, and the open state setter
 */
export function DomainDialog({
	projectId,
	domain,
	initialHost,
	onOpenChange,
}: DomainDialogProps) {
	const queryClient = useQueryClient()
	const [host, setHost] = useState(domain?.host ?? initialHost ?? "")
	const [displayName, setDisplayName] = useState(domain?.display_name ?? "")
	const [notes, setNotes] = useState(domain?.notes ?? "")
	const [hostError, setHostError] = useState<string | null>(null)
	const saveMutation = useMutation({
		mutationFn: (values: DomainFormValues) =>
			domain === undefined
				? createMinecraftDomain(
						queryClient,
						projectId,
						buildDomainRequest(values)
					)
				: updateMinecraftDomain(
						queryClient,
						projectId,
						domain.id,
						buildDomainUpdateRequest(values, domain.revision)
					),
		onSuccess: () => {
			toast.success(domain === undefined ? "Domain added." : "Domain saved.")
			onOpenChange(false)
		},
	})

	const submit = () => {
		if (!isDomainHostValid(normalizeDomainHost(host))) {
			setHostError(invalidDomainMessage)
			return
		}
		setHostError(null)
		saveMutation.mutate({ host, displayName, notes })
	}

	return (
		<FormDialog
			open
			onOpenChange={onOpenChange}
			title={domain === undefined ? "Add domain" : "Edit domain"}
			description={
				domain === undefined
					? "Only joins through listed domains are recorded."
					: undefined
			}
			onSubmit={submit}
			error={saveMutation.error}
			pending={saveMutation.isPending}
			submitLabel={domain === undefined ? "Add domain" : "Save"}
			pendingLabel="Saving…"
		>
			<Field data-invalid={hostError !== null || undefined}>
				<FieldLabel htmlFor="domain-host">Host</FieldLabel>
				<Input
					id="domain-host"
					autoComplete="off"
					placeholder="play.example.com"
					maxLength={253}
					aria-invalid={hostError !== null}
					value={host}
					onChange={(event) => {
						setHost(event.target.value)
						setHostError(null)
					}}
				/>
				<FieldError>{hostError}</FieldError>
			</Field>
			<Field>
				<FieldLabel htmlFor="domain-label">Label (optional)</FieldLabel>
				<Input
					id="domain-label"
					maxLength={64}
					value={displayName}
					onChange={(event) => setDisplayName(event.target.value)}
				/>
			</Field>
			<Field>
				<FieldLabel htmlFor="domain-notes">Notes (optional)</FieldLabel>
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

type DomainRemoveDialogProps = {
	projectId: string
	domain: MinecraftDomain
	onOpenChange: (open: boolean) => void
}

/**
 * Confirms removing a listed domain. Joins through the host stop being recorded; the history already
 * stored stays.
 *
 * @param props the project, the domain to remove and the open state setter
 */
export function DomainRemoveDialog({
	projectId,
	domain,
	onOpenChange,
}: DomainRemoveDialogProps) {
	const queryClient = useQueryClient()
	return (
		<ConfirmDialog
			open
			onOpenChange={onOpenChange}
			title={`Remove ${domain.host}?`}
			description="Joins through this host stop being recorded. History already stored stays."
			confirmLabel="Remove domain"
			destructive
			onConfirm={async () => {
				await deleteMinecraftDomain(
					queryClient,
					projectId,
					domain.id,
					domain.revision
				)
				toast.success("Domain removed.")
			}}
		/>
	)
}
