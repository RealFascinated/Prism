import { useQuery, useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { useId, useState } from "react"
import { CreateNamedDialog } from "@/components/create-named-dialog"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
import { Field, FieldLabel } from "@/components/ui/field"
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"
import { api } from "@/lib/api"
import { toApiError, errorMessage } from "@/lib/api-error"
import { defaultProjectType, projectTypesQuery } from "@/lib/queries/packs"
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

	const typeItems = (projectTypes.data ?? []).map((projectType) => ({
		value: projectType.type,
		label: projectType.label,
	}))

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
						<Select
							items={typeItems}
							value={type}
							disabled={!projectTypes.data}
							onValueChange={(next) => next && setType(next)}
						>
							<SelectTrigger id={typeFieldId} className="w-full">
								<SelectValue />
							</SelectTrigger>
							<SelectContent>
								{typeItems.map((item) => (
									<SelectItem key={item.value} value={item.value}>
										{item.label}
									</SelectItem>
								))}
							</SelectContent>
						</Select>
					</Field>
				)
			}
			create={async (values) => {
				const { data, error, response } = await api.POST(
					"/api/v1/orgs/{orgId}/projects",
					{ params: { path: { orgId } }, body: { ...values, type } }
				)
				if (!data) {
					throw toApiError(error, response)
				}
				await queryClient.invalidateQueries({
					queryKey: queryKeys.orgProjects(orgId),
				})
				return { slug: data.slug ?? values.slug }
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
