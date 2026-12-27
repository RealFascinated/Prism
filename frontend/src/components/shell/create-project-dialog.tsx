import { useQuery, useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { useId, useState } from "react"
import { OptionSelect } from "@/components/shared/option-select"
import { CreateNamedDialog } from "@/components/shared/create-named-dialog"
import { FormMessage } from "@/components/shared/form-message"
import { Button } from "@/components/ui/button"
import { Field, FieldLabel } from "@/components/ui/field"
import { api } from "@/lib/http/api"
import { errorMessage } from "@/lib/http/api-error"
import { requireData } from "@/lib/http/api-request"
import {
	defaultProjectType,
	projectTypesQuery,
} from "@/lib/queries/workspace/packs"
import { queryKeys } from "@/lib/queries/keys"

type CreateProjectDialogProps = {
	orgId: string
	orgSlug: string
	open: boolean
	onOpenChange: (open: boolean) => void
}

export function CreateProjectDialog({
	orgId,
	orgSlug,
	open,
	onOpenChange,
}: CreateProjectDialogProps) {
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const typeFieldId = useId()
	const projectTypes = useQuery(projectTypesQuery)
	const [type, setType] = useState(defaultProjectType)
	const [wasOpen, setWasOpen] = useState(open)

	// Each reopen starts from the default type. Done during render so the dialog
	// never paints the previous choice.
	if (open !== wasOpen) {
		setWasOpen(open)
		if (open) {
			setType(defaultProjectType)
		}
	}

	return (
		<CreateNamedDialog
			open={open}
			onOpenChange={onOpenChange}
			title="Create project"
			description="Each project has its own events and keys."
			submitLabel="Create project"
			submitDisabled={!projectTypes.data}
			extraFields={
				projectTypes.isError ? (
					<div className="flex flex-col items-start gap-2">
						<FormMessage message={errorMessage(projectTypes.error)} />
						<Button
							type="button"
							variant="outline"
							size="sm"
							onClick={() => void projectTypes.refetch()}
						>
							Try again
						</Button>
					</div>
				) : (
					<Field>
						<FieldLabel htmlFor={typeFieldId}>Type</FieldLabel>
						<OptionSelect
							id={typeFieldId}
							className="w-full"
							value={type}
							disabled={!projectTypes.data}
							options={Object.fromEntries(
								(projectTypes.data ?? []).map((projectType) => [
									projectType.type,
									projectType.label,
								])
							)}
							onValueChange={setType}
						/>
					</Field>
				)
			}
			create={async (values) => {
				const data = requireData(
					await api.POST("/api/v1/orgs/{orgId}/projects", {
						params: { path: { orgId } },
						body: { ...values, type },
					})
				)
				await queryClient.invalidateQueries({
					queryKey: queryKeys.orgProjects(orgId),
				})
				return { slug: data.slug }
			}}
			onCreated={(created) =>
				navigate({
					to: "/$orgSlug/$projectSlug",
					params: { orgSlug, projectSlug: created.slug },
				})
			}
		/>
	)
}
