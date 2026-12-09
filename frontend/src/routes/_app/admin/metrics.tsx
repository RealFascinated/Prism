import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { useMemo } from "react"
import { EmptyState } from "@/components/empty-state"
import { StaticDashboardViewer } from "@/components/static-dashboard-viewer"
import { ApiError } from "@/lib/api-error"
import { parseDashboardDefinition } from "@/lib/dashboard-definition"
import { adminMetricsQuery } from "@/lib/queries/admin"
import { dashboardSearchSchema } from "@/lib/queries/dashboard-page"

export const Route = createFileRoute("/_app/admin/metrics")({
	validateSearch: dashboardSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: "Metrics · Prism" }] }),
	loader: async ({ context }) => {
		const metrics = await context.queryClient
			.ensureQueryData(adminMetricsQuery)
			.catch((error: unknown) => {
				if (error instanceof ApiError && error.code === "metrics_unavailable") {
					return null
				}
				throw error
			})
		return { metrics, now: Date.now() }
	},
	component: MetricsPage,
})

function MetricsPage() {
	const { metrics, now } = Route.useLoaderData()
	const search = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const definition = useMemo(
		() => (metrics ? parseDashboardDefinition(metrics.definition) : null),
		[metrics]
	)

	if (!metrics || !definition) {
		return <EmptyState title="Metrics are turned off." />
	}
	return (
		<StaticDashboardViewer
			projectId={metrics.projectId}
			definition={definition}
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
	)
}
