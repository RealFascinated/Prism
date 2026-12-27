import { useIsFetching } from "@tanstack/react-query"
import { useCallback, useMemo } from "react"
import { DashboardGrid } from "@/components/dashboard/dashboard-grid"
import { DashboardPanel } from "@/components/panels/dashboard-panel"
import { DashboardRow } from "@/components/dashboard/dashboard-row"
import { EmptyState } from "@/components/shared/empty-state"
import { PageTitle } from "@/components/shell/page-header"
import { PageToolbar } from "@/components/shell/page-toolbar"
import { RefreshControl } from "@/components/dashboard/refresh-control"
import { TimeRangePicker } from "@/components/shared/time-range-picker"
import { VariableCombobox } from "@/components/dashboard/variable-combobox"
import {
	type DashboardDefinition,
	type DashboardPanel as DashboardPanelDefinition,
	isRow,
	refreshIntervalMs,
	refreshChoicesFor,
	type DashboardViewSearch,
} from "@/lib/dashboard/dashboards"
import { resolveDashboardView } from "@/lib/dashboard/dashboard-variables"
import { useDashboardRefresh } from "@/hooks/use-dashboard-refresh"
import { useTimeAnchor } from "@/hooks/use-time-anchor"
import { useRowCollapse } from "@/lib/dashboard/use-row-collapse"
import { queryKeys } from "@/lib/queries/keys"

const ignoreLayout = () => {}

type StaticDashboardViewerProps = {
	title: string
	projectId: string
	definition: DashboardDefinition
	/** Names this dashboard in the query cache; it must differ between static dashboards of one project. */
	scopeKey: string
	/** Epoch milliseconds the page resolved the range at, so the server and client render the same range. */
	now: number
	search: DashboardViewSearch
	onSearchChange: (patch: Partial<DashboardViewSearch>) => void
}

/**
 * Shows a dashboard that is not stored: the time range, variables, refresh and row
 * collapsing work like a normal dashboard, but nothing can be edited or saved, and
 * collapsing a row lasts until the page is left.
 */
export function StaticDashboardViewer({
	title,
	projectId,
	definition,
	scopeKey,
	now,
	search,
	onSearchChange,
}: StaticDashboardViewerProps) {
	const panelsKey = queryKeys.dashboardPanels(projectId, scopeKey)
	const loadingPanels = useIsFetching({ queryKey: panelsKey })

	const { timeRange, refresh, variableValues } = useMemo(
		() => resolveDashboardView(definition, search, new Date(now)),
		[definition, search, now]
	)
	const anchor = useTimeAnchor(now, [
		timeRange.from,
		timeRange.to,
		JSON.stringify(variableValues),
	])
	const refreshPanels = useDashboardRefresh(
		panelsKey,
		refreshIntervalMs(refresh),
		anchor
	)
	const refreshChoices = refreshChoicesFor(refresh)
	const variables = definition.variables ?? []
	const chosen = search.vars ?? {}

	const panels = definition.panels
	const { memberCounts, collapsedRows, gridPanels, toggleRow } = useRowCollapse(
		panels,
		false
	)
	const renderPanel = useCallback(
		(panel: DashboardPanelDefinition) =>
			isRow(panel) ? (
				<DashboardRow
					row={panel}
					collapsed={collapsedRows.has(panel.id)}
					panelCount={memberCounts.get(panel.id) ?? 0}
					onToggle={toggleRow}
				/>
			) : (
				<DashboardPanel
					projectId={projectId}
					scopeKey={scopeKey}
					panel={panel}
					timeRange={timeRange}
					variableValues={variableValues}
					anchor={anchor}
				/>
			),
		[
			collapsedRows,
			memberCounts,
			toggleRow,
			projectId,
			scopeKey,
			timeRange,
			variableValues,
			anchor,
		]
	)

	return (
		<div className="flex flex-col gap-4">
			<PageToolbar
				start={
					<>
						<PageTitle>{title}</PageTitle>
						{variables.map((variable) => (
							<VariableCombobox
								key={variable.name}
								projectId={projectId}
								label={variable.label ?? variable.name}
								property={variable.property}
								actorKind={variable.actor_kind}
								dimensionKey={variable.property}
								value={variableValues[variable.name]}
								onValueChange={(next) =>
									onSearchChange({ vars: { ...chosen, [variable.name]: next } })
								}
							/>
						))}
					</>
				}
			>
				<TimeRangePicker
					range={timeRange}
					onChange={(next) => onSearchChange(next)}
				/>
				<RefreshControl
					interval={refresh}
					choices={refreshChoices}
					loading={loadingPanels > 0}
					onRefresh={refreshPanels}
					onIntervalChange={(next) => onSearchChange({ refresh: next })}
				/>
			</PageToolbar>
			{panels.length === 0 ? (
				<EmptyState
					title="No panels yet"
					description="This dashboard has nothing to show."
				/>
			) : (
				<DashboardGrid
					panels={gridPanels}
					editing={false}
					onLayoutChange={ignoreLayout}
					onRowMove={ignoreLayout}
				>
					{renderPanel}
				</DashboardGrid>
			)}
		</div>
	)
}
