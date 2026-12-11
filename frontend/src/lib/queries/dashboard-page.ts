import type { QueryClient } from "@tanstack/react-query"
import { notFound } from "@tanstack/react-router"
import { z } from "zod"
import { ApiError } from "@/lib/api-error"
import { parseDashboardDefinition } from "@/lib/dashboard-definition"
import { savedCollapsedRows, visibleDataPanels } from "@/lib/dashboard-rows"
import {
	defaultStatReduction,
	refreshIntervalMs,
	resolveDashboardView,
} from "@/lib/dashboards"
import { panelQuery } from "@/lib/queries/analytics"
import { dashboardQuery } from "@/lib/queries/dashboards"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { showsComparison } from "@/lib/stat"
import { timeRangeSearchSchema } from "@/lib/time-range"

export const dashboardSearchSchema = timeRangeSearchSchema.extend({
	refresh: z.string().optional().catch(undefined),
	vars: z.record(z.string(), z.string()).optional().catch(undefined),
})

export type DashboardSearch = z.infer<typeof dashboardSearchSchema>

export function dashboardLoaderDeps(search: DashboardSearch): DashboardSearch {
	return {
		from: search.from,
		to: search.to,
		refresh: search.refresh,
		vars: search.vars,
	}
}

/**
 * Loads a dashboard and warms the data of its visible panels, so every route that shows a
 * `DashboardViewer` renders the same way.
 *
 * @throws notFound when the dashboard does not exist
 * @returns the epoch milliseconds the view was resolved at, to pass to the viewer
 */
export async function loadDashboardPage(
	queryClient: QueryClient,
	projectId: string,
	dashboardId: string,
	deps: DashboardSearch
): Promise<{ now: number }> {
	const dashboard = await queryClient
		.ensureQueryData(dashboardQuery(projectId, dashboardId))
		.catch((error: unknown) => {
			throw error instanceof ApiError && error.status === 404
				? notFound()
				: error
		})
	const definition = parseDashboardDefinition(dashboard.definition)
	const now = Date.now()
	const { timeRange, refresh, variableValues } = resolveDashboardView(
		definition,
		deps,
		new Date(now)
	)
	const queryInput = {
		projectId,
		dashboardId,
		variableValues,
		timeRange,
		refetchIntervalMs: refreshIntervalMs(refresh),
	}
	await prefetchPageData(
		visibleDataPanels(
			definition.panels,
			savedCollapsedRows(definition.panels)
		).flatMap((panel) => [
			queryClient.prefetchQuery(
				panelQuery({ ...queryInput, panel, previous: false })
			),
			...(panel.type === "stat" &&
			showsComparison(panel.display?.reduce ?? defaultStatReduction)
				? [
						queryClient.prefetchQuery(
							panelQuery({ ...queryInput, panel, previous: true })
						),
					]
				: []),
		])
	)
	return { now }
}
