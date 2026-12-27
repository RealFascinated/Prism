import type { QueryClient } from "@tanstack/react-query"
import { notFound } from "@tanstack/react-router"
import { z } from "zod"
import { ApiError } from "@/lib/http/api-error"
import { parseDashboardDefinition } from "@/lib/dashboard/dashboard-definition"
import {
	effectiveCollapsedRows,
	firstScreenDataPanels,
} from "@/lib/dashboard/dashboard-rows"
import { resolveDashboardView } from "@/lib/dashboard/dashboard-variables"
import { panelQuery } from "@/lib/queries/dashboard/analytics"
import { dashboardQuery } from "@/lib/queries/dashboard/dashboards"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { createTimeAnchor } from "@/lib/format/time-anchor"
import { timeRangeSearchSchema } from "@/lib/format/time-range"

export const dashboardSearchSchema = timeRangeSearchSchema.extend({
	refresh: z.string().optional().catch(undefined),
	vars: z.record(z.string(), z.string()).optional().catch(undefined),
})

type DashboardSearch = z.infer<typeof dashboardSearchSchema>

/**
 * Loads a dashboard and warms the data of the panels on its first screen, so every route that shows a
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
	const { timeRange, variableValues } = resolveDashboardView(
		definition,
		deps,
		new Date(now)
	)
	const queryInput = {
		projectId,
		scopeKey: dashboardId,
		variableValues,
		timeRange,
		anchor: createTimeAnchor(now),
	}
	await prefetchPageData(
		firstScreenDataPanels(
			definition.panels,
			effectiveCollapsedRows(definition.panels, new Set())
		).map((panel) =>
			queryClient.prefetchQuery(panelQuery({ ...queryInput, panel }))
		)
	)
	return { now }
}
