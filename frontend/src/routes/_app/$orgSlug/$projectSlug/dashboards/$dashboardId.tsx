import { pageTitle } from "@/lib/page-title"
import { Link, createFileRoute } from "@tanstack/react-router"
import { DashboardViewer } from "@/components/dashboard/dashboard-viewer"
import { ProjectNotFound } from "@/components/shell/project-not-found"
import { EntityNotFound } from "@/components/shared/empty-state"
import { projectCanEditDashboards } from "@/lib/project/entities"
import {
	dashboardSearchSchema,
	loadDashboardPage,
} from "@/lib/queries/dashboard/dashboard-page"
import { dashboardQuery } from "@/lib/queries/dashboard/dashboards"
import { useProject } from "@/lib/project/use-project"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/dashboards/$dashboardId"
)({
	validateSearch: dashboardSearchSchema,
	staticData: { fullWidth: true },
	loaderDeps: ({ search }) => search,
	loader: async ({ context, params, deps }) => {
		const view = await loadDashboardPage(
			context.queryClient,
			context.project.id,
			params.dashboardId,
			deps
		)
		const dashboard = context.queryClient.getQueryData(
			dashboardQuery(context.project.id, params.dashboardId).queryKey
		)
		return { ...view, name: dashboard?.name }
	},
	notFoundComponent: DashboardNotFound,
	component: DashboardPage,
	head: ({ loaderData }) => ({
		meta: [{ title: pageTitle(loaderData?.name ?? "Dashboard not found") }],
	}),
})

function DashboardNotFound() {
	const { orgSlug, projectSlug } = Route.useParams()
	return (
		<EntityNotFound
			title="Dashboard not found"
			description="It may have been deleted."
			back={
				<Link to="/$orgSlug/$projectSlug" params={{ orgSlug, projectSlug }} />
			}
			label="Back to overview"
		/>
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
