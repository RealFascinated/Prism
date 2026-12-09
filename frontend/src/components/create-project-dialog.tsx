import { useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { CreateNamedDialog } from "@/components/create-named-dialog"
import { api } from "@/lib/api"
import { toApiError } from "@/lib/api-error"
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

	return (
		<CreateNamedDialog
			open={open}
			onOpenChange={onOpenChange}
			title="Create project"
			description="Each project has its own events and keys."
			submitLabel="Create project"
			create={async (values) => {
				const { data, error, response } = await api.POST(
					"/api/v1/orgs/{orgId}/projects",
					{ params: { path: { orgId } }, body: values }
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
