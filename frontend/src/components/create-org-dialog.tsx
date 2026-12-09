import { useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { CreateNamedDialog } from "@/components/create-named-dialog"
import { api } from "@/lib/api"
import { toApiError } from "@/lib/api-error"
import { queryKeys } from "@/lib/queries/keys"

type CreateOrgDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
}

export function CreateOrgDialog({ open, onOpenChange }: CreateOrgDialogProps) {
	const queryClient = useQueryClient()
	const navigate = useNavigate()

	return (
		<CreateNamedDialog
			open={open}
			onOpenChange={onOpenChange}
			title="Create organisation"
			description="Organisations group your projects and people."
			submitLabel="Create organisation"
			create={async (values) => {
				const { data, error, response } = await api.POST("/api/v1/orgs", {
					body: values,
				})
				if (!data) {
					throw toApiError(error, response)
				}
				await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
				return { slug: data.slug ?? values.slug }
			}}
			onCreated={(created) =>
				navigate({ to: "/$orgSlug", params: { orgSlug: created.slug } })
			}
		/>
	)
}
