import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { EmptyState } from "@/components/empty-state"
import { GeoStatusPanel } from "@/components/geo-status-panel"
import { StaticDashboardViewer } from "@/components/static-dashboard-viewer"
import { ApiError } from "@/lib/api-error"
import { parseDashboardDefinition } from "@/lib/dashboard-definition"
import { pageTitle } from "@/lib/page-title"
import { adminGeoStatusQuery, adminMetricsQuery } from "@/lib/queries/admin"
import { dashboardSearchSchema } from "@/lib/queries/dashboard-page"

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
		const geo = await context.queryClient.ensureQueryData(adminGeoStatusQuery)
		return {
			geo,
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
	const { geo, metrics, now } = Route.useLoaderData()
	const search = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })

	if (!metrics) {
		return (
			<div className="space-y-6">
				<GeoStatusPanel status={geo} />
				<EmptyState title="Metrics are turned off." />
			</div>
		)
	}
	return (
		<div className="space-y-6">
			<GeoStatusPanel status={geo} />
			<StaticDashboardViewer
				projectId={metrics.projectId}
				definition={metrics.definition}
				scopeKey="admin-metrics"
				now={now}
				search={search}
				onSearchChange={(patch) =>
					void navigate({
						search: (previous) => ({ ...previous, ...patch }),
						replace: true,
					})
				}
			/>
		</div>
	)
}
