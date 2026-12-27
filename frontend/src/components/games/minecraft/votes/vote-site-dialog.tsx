import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { FormDialog } from "@/components/shared/form-dialog"
import { OptionSelect } from "@/components/shared/option-select"
import { Field, FieldError, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Switch } from "@/components/ui/switch"
import {
	buildVoteSiteRequest,
	buildVoteSiteUpdateRequest,
	type ListedVoteSite,
	type VoteSiteFormErrors,
	type VoteSiteFormValues,
	validateVoteSiteForm,
} from "@/lib/games/vote-site-form"
import {
	createMinecraftVoteSite,
	deleteMinecraftVoteSite,
	updateMinecraftVoteSite,
} from "@/lib/queries/servers/vote-sites"

type VoteSiteDialogProps = {
	projectId: string
	/** The site being edited; left out when adding one. */
	site?: ListedVoteSite
	/** The active servers a vote can be received by, keyed by server ID. */
	reporterOptions: Record<string, string>
	onOpenChange: (open: boolean) => void
}

/**
 * Adds a vote site or edits one. The name is checked for its shape when adding, and a reporter is
 * required; the backend decides the rest and its refusals show in the dialog.
 *
 * @param props the project, the site being edited if any, the servers to pick from and the open state setter
 */
export function VoteSiteDialog({
	projectId,
	site,
	reporterOptions,
	onOpenChange,
}: VoteSiteDialogProps) {
	const queryClient = useQueryClient()
	const [serviceName, setServiceName] = useState(site?.site ?? "")
	const [name, setName] = useState(site?.name ?? "")
	const [reporterId, setReporterId] = useState(site?.reporter_id ?? "")
	const [enabled, setEnabled] = useState(site?.enabled ?? true)
	const [errors, setErrors] = useState<VoteSiteFormErrors>({})
	const saveMutation = useMutation({
		mutationFn: (values: VoteSiteFormValues) =>
			site === undefined
				? createMinecraftVoteSite(
						queryClient,
						projectId,
						buildVoteSiteRequest(values)
					)
				: updateMinecraftVoteSite(
						queryClient,
						projectId,
						site.id,
						buildVoteSiteUpdateRequest(values, site.revision)
					),
		onSuccess: () => {
			toast.success(
				site === undefined ? "Vote site added." : "Vote site saved."
			)
			onOpenChange(false)
		},
	})

	const submit = () => {
		const values: VoteSiteFormValues = {
			site: serviceName,
			name,
			reporterId,
			enabled,
		}
		const formErrors = validateVoteSiteForm(values, site === undefined)
		setErrors(formErrors)
		if (formErrors.site === undefined && formErrors.reporter === undefined) {
			saveMutation.mutate(values)
		}
	}

	return (
		<FormDialog
			open
			onOpenChange={onOpenChange}
			title={site === undefined ? "Add vote site" : "Edit vote site"}
			description={
				site === undefined ? "Use the service name sent with votes." : undefined
			}
			onSubmit={submit}
			error={saveMutation.error}
			pending={saveMutation.isPending}
			submitLabel={site === undefined ? "Add vote site" : "Save"}
			pendingLabel="Saving…"
		>
			<Field data-invalid={errors.site !== undefined || undefined}>
				<FieldLabel htmlFor="vote-site-service">Service name</FieldLabel>
				<Input
					id="vote-site-service"
					autoComplete="off"
					placeholder="example-vote-list"
					maxLength={64}
					disabled={site !== undefined}
					aria-invalid={errors.site !== undefined}
					value={serviceName}
					onChange={(event) => {
						setServiceName(event.target.value)
						setErrors((current) => ({ ...current, site: undefined }))
					}}
				/>
				<FieldError>{errors.site}</FieldError>
			</Field>
			<Field>
				<FieldLabel htmlFor="vote-site-name">Name (optional)</FieldLabel>
				<Input
					id="vote-site-name"
					maxLength={64}
					value={name}
					onChange={(event) => setName(event.target.value)}
				/>
			</Field>
			<Field data-invalid={errors.reporter !== undefined || undefined}>
				<FieldLabel htmlFor="vote-site-reporter">Reporter</FieldLabel>
				<OptionSelect
					id="vote-site-reporter"
					aria-label="Reporter"
					value={reporterId}
					options={reporterOptions}
					onValueChange={(next) => {
						setReporterId(next)
						setErrors((current) => ({ ...current, reporter: undefined }))
					}}
				/>
				<FieldError>{errors.reporter}</FieldError>
			</Field>
			<Field orientation="horizontal">
				<FieldLabel htmlFor="vote-site-enabled">Enabled</FieldLabel>
				<Switch
					id="vote-site-enabled"
					checked={enabled}
					onCheckedChange={setEnabled}
				/>
			</Field>
		</FormDialog>
	)
}

type VoteSiteRemoveDialogProps = {
	projectId: string
	site: ListedVoteSite
	onOpenChange: (open: boolean) => void
}

/**
 * Confirms removing a vote site. Votes from its service stop being recorded and votes from that
 * service no longer add it back; the history already stored stays.
 *
 * @param props the project, the site to remove and the open state setter
 */
export function VoteSiteRemoveDialog({
	projectId,
	site,
	onOpenChange,
}: VoteSiteRemoveDialogProps) {
	const queryClient = useQueryClient()
	return (
		<ConfirmDialog
			open
			onOpenChange={onOpenChange}
			title={`Remove ${site.site}?`}
			description="Votes from this site stop being recorded, and new votes will not add it back. History already stored stays."
			confirmLabel="Remove vote site"
			destructive
			onConfirm={async () => {
				await deleteMinecraftVoteSite(
					queryClient,
					projectId,
					site.id,
					site.revision
				)
				toast.success("Vote site removed.")
			}}
		/>
	)
}
