import { useQuery } from "@tanstack/react-query"
import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { GettingStarted } from "@/components/getting-started"
import { ProjectGate } from "@/components/project-gate"
import { StaticDashboardViewer } from "@/components/static-dashboard-viewer"
import { Skeleton } from "@/components/ui/skeleton"
import { errorMessage } from "@/lib/api-error"
import { dashboardSearchSchema } from "@/lib/queries/dashboard-page"
import { overviewDashboardQuery } from "@/lib/queries/dashboards"
import { prefetchPageData } from "@/lib/queries/prefetch"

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

	return (
		<ProjectGate orgSlug={orgSlug} projectSlug={projectSlug}>
			{({ project }) => (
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
					gettingStarted={
						<details className="group">
							<summary className="w-fit cursor-pointer text-sm text-muted-foreground hover:text-foreground">
								Send events from your code
							</summary>
							<div className="mt-3">
								<GettingStarted orgSlug={orgSlug} projectSlug={projectSlug} />
							</div>
						</details>
					}
				/>
			)}
		</ProjectGate>
	)
}

type OverviewDashboardProps = Pick<
	React.ComponentProps<typeof StaticDashboardViewer>,
	"projectId" | "now" | "search" | "onSearchChange"
> & { gettingStarted: React.ReactNode }

function OverviewDashboard({
	projectId,
	now,
	search,
	onSearchChange,
	gettingStarted,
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
		<div className="flex flex-col gap-4">
			<StaticDashboardViewer
				projectId={projectId}
				definition={overview.data}
				scopeKey="overview"
				now={now}
				search={search}
				onSearchChange={onSearchChange}
			/>
			<div className="mx-auto w-full max-w-6xl">{gettingStarted}</div>
		</div>
	)
}
