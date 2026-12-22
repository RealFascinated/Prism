import { useQuery } from "@tanstack/react-query"
import { StaticDashboardViewer } from "@/components/static-dashboard-viewer"
import { PageTitle } from "@/components/page-header"
import { PageToolbar } from "@/components/page-toolbar"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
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
		return (
			<div className="flex flex-col gap-4">
				<PageToolbar start={<PageTitle>Overview</PageTitle>} />
				<Skeleton className="h-64 w-full" />
			</div>
		)
	}
	if (overview.isError) {
		return (
			<div className="flex flex-col gap-4">
				<PageToolbar start={<PageTitle>Overview</PageTitle>} />
				<FormMessage message={errorMessage(overview.error)} />
				<Button
					className="self-start"
					variant="outline"
					onClick={() => void overview.refetch()}
				>
					Retry
				</Button>
			</div>
		)
	}
	return (
		<StaticDashboardViewer
			title="Overview"
			projectId={projectId}
			definition={overview.data}
			scopeKey="overview"
			now={now}
			search={search}
			onSearchChange={onSearchChange}
		/>
	)
}
