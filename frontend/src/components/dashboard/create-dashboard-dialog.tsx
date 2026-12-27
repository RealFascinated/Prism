import { useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { DashboardFormDialog } from "@/components/dashboard/dashboard-form-dialog"
import { createDashboard } from "@/lib/dashboard/dashboards"
import { queryKeys } from "@/lib/queries/keys"

type CreateDashboardDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	orgSlug: string
	projectSlug: string
	projectId: string
}

/** Creates a dashboard with the starter definition and opens it. */
export function CreateDashboardDialog({
	open,
	onOpenChange,
	orgSlug,
	projectSlug,
	projectId,
}: CreateDashboardDialogProps) {
	const queryClient = useQueryClient()
	const navigate = useNavigate()

	return (
		<DashboardFormDialog
			open={open}
			onOpenChange={onOpenChange}
			title="New dashboard"
			description="Start with one chart of all events."
			submitLabel="Create dashboard"
			onSubmit={async (values) => {
				const created = await createDashboard(projectId, values)
				await queryClient.invalidateQueries({
					queryKey: queryKeys.dashboards(projectId),
				})
				await navigate({
					to: "/$orgSlug/$projectSlug/dashboards/$dashboardId",
					params: { orgSlug, projectSlug, dashboardId: created.id },
				})
			}}
		/>
	)
}
