import { Link, createFileRoute } from "@tanstack/react-router"
import { DashboardViewer } from "@/components/dashboard-viewer"
import { ProjectNotFound } from "@/components/project-not-found"
import { EmptyState } from "@/components/empty-state"
import { Button } from "@/components/ui/button"
import { projectCanEditDashboards } from "@/lib/entities"
import {
	dashboardSearchSchema,
	loadDashboardPage,
} from "@/lib/queries/dashboard-page"
import { useProject } from "@/lib/use-project"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/dashboards/$dashboardId"
)({
	validateSearch: dashboardSearchSchema,
	staticData: { fullWidth: true },
	loaderDeps: ({ search }) => search,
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
	const { project } = useProject(orgSlug, projectSlug)

	if (!project) {
		return <ProjectNotFound />
	}
	return (
		<DashboardViewer
			projectId={project.id}
			archived={!!project.archivedAt}
			canEdit={projectCanEditDashboards(project)}
			dashboardId={dashboardId}
			now={now}
			search={search}
		/>
	)
}
