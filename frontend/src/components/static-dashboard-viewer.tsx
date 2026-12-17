import { useIsFetching, useQueryClient } from "@tanstack/react-query"
import { useCallback, useMemo } from "react"
import { DashboardGrid } from "@/components/dashboard-grid"
import { DashboardPanel } from "@/components/dashboard-panel"
import { DashboardRow } from "@/components/dashboard-row"
import { EmptyState } from "@/components/empty-state"
import { PageToolbar } from "@/components/page-toolbar"
import { RefreshControl } from "@/components/refresh-control"
import { TimeRangePicker } from "@/components/time-range-picker"
import { VariableCombobox } from "@/components/variable-combobox"
import {
	type DashboardDefinition,
	type DashboardPanel as DashboardPanelDefinition,
	isRow,
	refreshIntervalMs,
	refreshChoicesFor,
	type DashboardViewSearch,
} from "@/lib/dashboards"
import { resolveDashboardView } from "@/lib/dashboard-variables"
import { useRowCollapse } from "@/lib/use-row-collapse"
import { queryKeys } from "@/lib/queries/keys"

const ignoreLayout = () => {}

type StaticDashboardViewerProps = {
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
	projectId,
	definition,
	scopeKey,
	now,
	search,
	onSearchChange,
}: StaticDashboardViewerProps) {
	const queryClient = useQueryClient()
	const panelsKey = queryKeys.dashboardPanels(projectId, scopeKey)
	const loadingPanels = useIsFetching({ queryKey: panelsKey })

	const { timeRange, refresh, variableValues } = useMemo(
		() => resolveDashboardView(definition, search, new Date(now)),
		[definition, search, now]
	)
	const refreshChoices = refreshChoicesFor(refresh)
	const variables = definition.variables ?? []
	const chosen = search.vars ?? {}

	const panels = definition.panels
	const { memberCounts, collapsedRows, gridPanels, toggleRow } = useRowCollapse(
		panels,
		false
	)
	const refreshMs = refreshIntervalMs(refresh)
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
					refetchIntervalMs={refreshMs}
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
			refreshMs,
		]
	)

	return (
		<div className="flex flex-col gap-4">
			<PageToolbar
				start={variables.map((variable) => (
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
			>
				<TimeRangePicker
					range={timeRange}
					onChange={(next) => onSearchChange(next)}
				/>
				<RefreshControl
					interval={refresh}
					choices={refreshChoices}
					loading={loadingPanels > 0}
					onRefresh={() =>
						void queryClient.invalidateQueries({ queryKey: panelsKey })
					}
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
					layoutLocked={false}
					onLayoutChange={ignoreLayout}
					onRowMove={ignoreLayout}
				>
					{renderPanel}
				</DashboardGrid>
			)}
		</div>
	)
}
