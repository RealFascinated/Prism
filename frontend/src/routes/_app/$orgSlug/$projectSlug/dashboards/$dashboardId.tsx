import { Link, createFileRoute } from "@tanstack/react-router"
import { DashboardViewer } from "@/components/dashboard-viewer"
import { ProjectGate } from "@/components/project-gate"
import { EmptyState } from "@/components/empty-state"
import { Button } from "@/components/ui/button"
import {
	dashboardLoaderDeps,
	dashboardSearchSchema,
	loadDashboardPage,
} from "@/lib/queries/dashboard-page"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/dashboards/$dashboardId"
)({
	validateSearch: dashboardSearchSchema,
	staticData: { fullWidth: true },
	loaderDeps: ({ search }) => dashboardLoaderDeps(search),
	loader: ({ context, params, deps }) =>
		loadDashboardPage(
			context.queryClient,
			context.project.id,
			params.dashboardId,
			deps
		),
	notFoundComponent: DashboardNotFound,
	component: DashboardPage,
})

function DashboardNotFound() {
	const { orgSlug, projectSlug } = Route.useParams()
	return (
		<EmptyState
			title="Dashboard not found"
			description="It may have been deleted."
		>
			<Button
				variant="outline"
				render={
					<Link to="/$orgSlug/$projectSlug" params={{ orgSlug, projectSlug }} />
				}
			>
				Back to overview
			</Button>
		</EmptyState>
	)
}

function DashboardPage() {
	const { orgSlug, projectSlug, dashboardId } = Route.useParams()
	const search = Route.useSearch()
	const { now } = Route.useLoaderData()

	return (
		<ProjectGate orgSlug={orgSlug} projectSlug={projectSlug}>
			{({ project }) => (
				<DashboardViewer
					projectId={project.id}
					archived={!!project.archivedAt}
					canEdit={project.role === "EDITOR" || project.role === "ADMIN"}
					dashboardId={dashboardId}
					now={now}
					search={search}
				/>
			)}
		</ProjectGate>
	)
}
