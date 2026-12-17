import { useQuery } from "@tanstack/react-query"
import { StaticDashboardViewer } from "@/components/static-dashboard-viewer"
import { Skeleton } from "@/components/ui/skeleton"
import { errorMessage } from "@/lib/api-error"
import type { DashboardViewSearch } from "@/lib/dashboards"
import { overviewDashboardQuery } from "@/lib/queries/dashboards"

type ProjectOverviewProps = {
	projectId: string
	now: number
	search: DashboardViewSearch
	onSearchChange: (patch: Partial<DashboardViewSearch>) => void
}

/**
 * The generic overview: the project's overview dashboard with its time controls. Projects whose
 * pack opens on another page reach it from their Overview entry.
 *
 * @param props.projectId the project whose overview loads
 * @param props.now epoch milliseconds the range resolved at
 * @param props.search the dashboard view state from the URL
 * @param props.onSearchChange writes changed view state back to the URL
 */
export function ProjectOverview({
	projectId,
	now,
	search,
	onSearchChange,
}: ProjectOverviewProps) {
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
