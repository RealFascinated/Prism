import { useQuery } from "@tanstack/react-query"
import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { StaticDashboardViewer } from "@/components/static-dashboard-viewer"
import { ProjectNotFound } from "@/components/project-not-found"
import { Skeleton } from "@/components/ui/skeleton"
import { errorMessage } from "@/lib/api-error"
import type { DashboardViewSearch } from "@/lib/dashboards"
import { dashboardSearchSchema } from "@/lib/queries/dashboard-page"
import { overviewDashboardQuery } from "@/lib/queries/dashboards"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { useProject } from "@/lib/use-project"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/")({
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
	component: ProjectPage,
})

function ProjectPage() {
	const { orgSlug, projectSlug } = Route.useParams()
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const { project } = useProject(orgSlug, projectSlug)

	if (!project) {
		return <ProjectNotFound />
	}
	return (
		<OverviewDashboard
			projectId={project.id}
			now={now}
			search={search}
			onSearchChange={(patch) =>
				void navigate({
					search: (previous) => ({ ...previous, ...patch }),
					replace: true,
				})
			}
		/>
	)
}

type OverviewDashboardProps = {
	projectId: string
	now: number
	search: DashboardViewSearch
	onSearchChange: (patch: Partial<DashboardViewSearch>) => void
}

function OverviewDashboard({
	projectId,
	now,
	search,
	onSearchChange,
}: OverviewDashboardProps) {
	const overview = useQuery(overviewDashboardQuery(projectId))

	if (overview.isPending) {
		return <Skeleton className="h-64 w-full" />
	}
	if (overview.isError) {
		return (
			<button
				type="button"
				className="w-fit text-left text-sm text-muted-foreground underline-offset-2 hover:underline"
				onClick={() => overview.refetch()}
			>
				{errorMessage(overview.error)} Retry
			</button>
		)
	}
	return (
		<StaticDashboardViewer
			projectId={projectId}
			definition={overview.data}
			scopeKey="overview"
			now={now}
			search={search}
			onSearchChange={onSearchChange}
		/>
	)
}
