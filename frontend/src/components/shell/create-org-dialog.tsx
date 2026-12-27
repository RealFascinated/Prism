import { useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { CreateNamedDialog } from "@/components/shared/create-named-dialog"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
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
				const data = requireData(
					await api.POST("/api/v1/orgs", {
						body: values,
					})
				)
				await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
				return { slug: data.slug }
			}}
			onCreated={(created) =>
				navigate({ to: "/$orgSlug", params: { orgSlug: created.slug } })
			}
		/>
	)
}
