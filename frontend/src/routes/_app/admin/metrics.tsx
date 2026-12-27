import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { EmptyState } from "@/components/shared/empty-state"
import { PageHeader } from "@/components/shell/page-header"
import { StaticDashboardViewer } from "@/components/dashboard/static-dashboard-viewer"
import { ApiError } from "@/lib/http/api-error"
import { parseDashboardDefinition } from "@/lib/dashboard/dashboard-definition"
import { pageTitle } from "@/lib/page-title"
import { adminMetricsQuery } from "@/lib/queries/workspace/admin"
import { dashboardSearchSchema } from "@/lib/queries/dashboard/dashboard-page"
import { replaceSearchPatcher } from "@/lib/replace-search"

export const Route = createFileRoute("/_app/admin/metrics")({
	validateSearch: dashboardSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Metrics") }] }),
	loader: async ({ context }) => {
		const metrics = await context.queryClient
			.ensureQueryData(adminMetricsQuery)
			.catch((error: unknown) => {
				if (error instanceof ApiError && error.code === "metrics_unavailable") {
					return null
				}
				throw error
			})
		return {
			metrics: metrics
				? {
						projectId: metrics.projectId,
						definition: parseDashboardDefinition(metrics.definition),
					}
				: null,
			now: Date.now(),
		}
	},
	component: MetricsPage,
})

function MetricsPage() {
	const { metrics, now } = Route.useLoaderData()
	const search = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const setSearch = replaceSearchPatcher(navigate)

	if (!metrics) {
		return (
			<div className="space-y-6">
				<PageHeader title="Metrics" />
				<EmptyState title="Metrics are turned off" />
			</div>
		)
	}
	return (
		<div className="space-y-6">
			<StaticDashboardViewer
				title="Metrics"
				projectId={metrics.projectId}
				definition={metrics.definition}
				scopeKey="admin-metrics"
				now={now}
				search={search}
				onSearchChange={setSearch}
			/>
		</div>
	)
}
