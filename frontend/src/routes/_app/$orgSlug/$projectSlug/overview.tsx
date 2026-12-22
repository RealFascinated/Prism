import { pageTitle } from "@/lib/page-title"
import { useNavigate, createFileRoute } from "@tanstack/react-router"
import { ProjectNotFound } from "@/components/project-not-found"
import { ProjectOverview } from "@/components/project-overview"
import type { DashboardViewSearch } from "@/lib/dashboards"
import { dashboardSearchSchema } from "@/lib/queries/dashboard-page"
import { overviewDashboardQuery } from "@/lib/queries/dashboards"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { useProject } from "@/lib/use-project"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/overview")({
	validateSearch: dashboardSearchSchema,
	staticData: { fullWidth: true },
	loader: async ({ context }) => {
		await prefetchPageData([
			context.queryClient.prefetchQuery(
				overviewDashboardQuery(context.project.id)
			),
		])
		return { now: Date.now() }
	},
	component: OverviewRoute,
	head: ({ match }) => ({
		meta: [
			{
				title: pageTitle(`Overview · ${match.context.project.name}`),
			},
		],
	}),
})

function OverviewRoute() {
	const { orgSlug, projectSlug } = Route.useParams()
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const { project } = useProject(orgSlug, projectSlug)

	if (!project) {
		return <ProjectNotFound />
	}
	return (
		<ProjectOverview
			projectId={project.id}
			now={now}
			search={search}
			onSearchChange={(patch: Partial<DashboardViewSearch>) =>
				void navigate({
					search: (previous) => ({ ...previous, ...patch }),
					replace: true,
				})
			}
		/>
	)
}
