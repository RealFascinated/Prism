import {
	useIsFetching,
	useMutation,
	useQueryClient,
	useSuspenseQuery,
} from "@tanstack/react-query"
import { useBlocker, useNavigate } from "@tanstack/react-router"
import {
	ArchiveIcon,
	ChevronDownIcon,
	PencilIcon,
	PlusIcon,
	RowsIcon,
	LogOutIcon,
	SettingsIcon,
} from "lucide-react"
import { useCallback, useMemo, useRef, useState } from "react"
import { toast } from "sonner"
import { AddPanelDialog } from "@/components/add-panel-dialog"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { DashboardGrid, preloadEditGrid } from "@/components/dashboard-grid"
import { DashboardPanel } from "@/components/dashboard-panel"
import { DashboardRow } from "@/components/dashboard-row"
import { DashboardSettingsSheet } from "@/components/dashboard-settings-sheet"
import { EmptyState } from "@/components/empty-state"
import { PageToolbar } from "@/components/page-toolbar"
import { RefreshControl } from "@/components/refresh-control"
import { PanelEditorSheet } from "@/components/panel-editor-sheet"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import { ButtonGroup, ButtonGroupSeparator } from "@/components/ui/button-group"
import { Separator } from "@/components/ui/separator"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import { TimeRangePicker } from "@/components/time-range-picker"
import { VariableCombobox } from "@/components/variable-combobox"
import { dashboardQuery } from "@/lib/queries/dashboards"
import { eventNamesQuery } from "@/lib/queries/events"
import { queryKeys } from "@/lib/queries/keys"
import { ApiError, errorMessage } from "@/lib/api-error"
import { parseDashboardDefinition } from "@/lib/dashboard-definition"
import {
	contentOf,
	seedFromView,
	useDashboardDraft,
} from "@/lib/dashboard-draft"
import { settingsErrors } from "@/lib/dashboard-settings"
import {
	displayPanels,
	effectiveCollapsedRows,
	groupIntoSections,
} from "@/lib/dashboard-rows"
import {
	type DashboardDefinition,
	type DashboardPanel as PanelDefinition,
	isRow,
	type PanelType,
	refreshIntervalMs,
	refreshOptions,
	saveDashboardDefinition,
	resolveDashboardView,
} from "@/lib/dashboards"

type DashboardViewerProps = {
	projectId: string
	archived: boolean
	canEdit: boolean
	dashboardId: string
	/** Epoch milliseconds the loader resolved the page at, so the server and client render the same range. */
	now: number
	search: {
		from?: string
		to?: string
		refresh?: string
		vars?: Record<string, string>
	}
}

/** Shows a dashboard; project editors can switch it to edit mode, which lives in component state only. */
export function DashboardViewer({
	projectId,
	archived,
	canEdit,
	dashboardId,
	now,
	search,
}: DashboardViewerProps) {
	const dashboard = useSuspenseQuery(dashboardQuery(projectId, dashboardId))

	const definition = parseDashboardDefinition(dashboard.data.definition)
	const editable = canEdit && !archived

	return (
		<div className="flex flex-col gap-4">
			{archived && (
				<Alert>
					<ArchiveIcon />
					<AlertTitle>This project is archived</AlertTitle>
					<AlertDescription>
						You can view this dashboard but not change it.
					</AlertDescription>
				</Alert>
			)}
			<Controls
				key={dashboardId}
				projectId={projectId}
				dashboardId={dashboardId}
				name={dashboard.data.name ?? ""}
				version={dashboard.data.version ?? 0}
				definition={definition}
				editable={editable}
				now={now}
				search={search}
			/>
		</div>
	)
}

type ControlsProps = {
	projectId: string
	dashboardId: string
	name: string
	version: number
	definition: DashboardDefinition
	editable: boolean
	now: number
	search: DashboardViewerProps["search"]
}

function Controls({
	projectId,
	dashboardId,
	name,
	version,
	definition,
	editable,
	now,
	search,
}: ControlsProps) {
	const navigate = useNavigate({
		from: "/$orgSlug/$projectSlug/dashboards/$dashboardId",
	})
	const queryClient = useQueryClient()
	const panelsKey = queryKeys.dashboardPanels(projectId, dashboardId)
	const [editingRequested, setEditingRequested] = useState(false)
	const editing = editable && editingRequested

	const saved = useMemo(() => contentOf(name, definition), [name, definition])
	const draft = useDashboardDraft(saved)
	const [baseVersion, setBaseVersion] = useState(version)
	const [addOpen, setAddOpen] = useState(false)
	const [settingsOpen, setSettingsOpen] = useState(false)
	const [editPanelId, setEditPanelId] = useState<string | null>(null)
	const [deleteId, setDeleteId] = useState<string | null>(null)
	const [deleteRowId, setDeleteRowId] = useState<string | null>(null)
	const [toggledRows, setToggledRows] = useState<ReadonlySet<string>>(new Set())
	const [discardOpen, setDiscardOpen] = useState(false)
	const [conflictOpen, setConflictOpen] = useState(false)
	const [saveFailure, setSaveFailure] = useState<{
		message: string
		panelId?: string
		panels: PanelDefinition[]
	} | null>(null)
	const dirtyRef = useRef(false)
	dirtyRef.current = editing && draft.isDirty

	const blocker = useBlocker({
		shouldBlockFn: ({ current, next }) =>
			dirtyRef.current && next.pathname !== current.pathname,
		enableBeforeUnload: () => dirtyRef.current,
		withResolver: true,
	})

	const current = editing ? draft.content : saved
	const view = useMemo(
		() => resolveDashboardView(current, search, new Date(now)),
		[current.time, current.refresh, current.variables, search, now]
	)
	const { timeRange, refresh, variableValues } = view
	const refreshChoices = [...new Set([...refreshOptions, refresh])]
	const variables = current.variables
	const settingsInvalid = Object.keys(settingsErrors(draft.content)).length > 0
	const chosen = search.vars ?? {}

	const panels = current.panels
	const sections = useMemo(() => groupIntoSections(panels), [panels])
	const memberCounts = useMemo(
		() =>
			new Map(
				sections.rows.map((section) => [section.row.id, section.panels.length])
			),
		[sections]
	)
	const collapsedRows = useMemo(
		() =>
			new Set(
				sections.rows
					.filter(
						(section) =>
							section.row.collapsed !==
							(!editing && toggledRows.has(section.row.id))
					)
					.map((section) => section.row.id)
			),
		[sections, editing, toggledRows]
	)
	const gridPanels = useMemo(
		() => displayPanels(panels, collapsedRows),
		[panels, collapsedRows]
	)
	const layoutLocked = editing && gridPanels.length !== panels.length
	const toggleRow = useCallback(
		(id: string) =>
			setToggledRows((previous) => {
				const next = new Set(previous)
				if (!next.delete(id)) {
					next.add(id)
				}
				return next
			}),
		[]
	)

	const saveError =
		editing && saveFailure?.panels === draft.panels ? saveFailure : null

	const setSearch = (patch: Partial<DashboardViewerProps["search"]>) =>
		void navigate({
			search: (previous) => ({ ...previous, ...patch }),
			replace: true,
		})

	const enterEditing = () => {
		draft.reset(
			seedFromView(saved, {
				timeRange,
				refresh,
				variableValues,
				collapsedRows: effectiveCollapsedRows(saved.panels, toggledRows),
			})
		)
		setBaseVersion(version)
		setSaveFailure(null)
		setEditingRequested(true)
		setSearch({
			from: undefined,
			to: undefined,
			refresh: undefined,
			vars: undefined,
		})
	}

	const leaveEditing = () => {
		setSaveFailure(null)
		setEditingRequested(false)
	}

	const save = useMutation({
		mutationFn: () =>
			saveDashboardDefinition(projectId, dashboardId, {
				name: draft.content.name.trim(),
				version: baseVersion,
				definition: {
					...definition,
					time: draft.content.time,
					refresh: draft.content.refresh,
					shared_crosshair: draft.content.sharedCrosshair,
					variables: draft.content.variables,
					panels: draft.content.panels,
				},
			}),
		onSuccess: (response) => {
			queryClient.setQueryData(
				dashboardQuery(projectId, dashboardId).queryKey,
				response
			)
			void queryClient.invalidateQueries({
				queryKey: queryKeys.dashboards(projectId),
				exact: true,
			})
			void queryClient.invalidateQueries({
				queryKey: queryKeys.dashboardRevisions(projectId, dashboardId),
			})
			setToggledRows(new Set())
			leaveEditing()
			toast.success("Dashboard saved.")
		},
		onError: (error) => {
			if (error instanceof ApiError && error.code === "version_conflict") {
				setConflictOpen(true)
				return
			}
			if (error instanceof ApiError && error.code === "invalid_dashboard") {
				const index = /panels\[(\d+)\]/.exec(error.message)?.[1]
				setSaveFailure({
					message: error.message,
					panelId:
						index === undefined ? undefined : draft.panels[Number(index)]?.id,
					panels: draft.panels,
				})
				return
			}
			toast.error(errorMessage(error))
		},
	})

	const fetchLatest = () =>
		queryClient.fetchQuery({
			...dashboardQuery(projectId, dashboardId),
			staleTime: 0,
		})

	const reloadLatest = useMutation({
		mutationFn: fetchLatest,
		onSuccess: (latest) => {
			draft.reset(
				contentOf(
					latest.name ?? "",
					parseDashboardDefinition(latest.definition)
				)
			)
			setBaseVersion(latest.version ?? 0)
			setConflictOpen(false)
		},
		onError: (error) => toast.error(errorMessage(error)),
	})

	const keepEditing = useMutation({
		mutationFn: fetchLatest,
		onSuccess: (latest) => {
			setBaseVersion(latest.version ?? 0)
			setConflictOpen(false)
		},
		onError: (error) => toast.error(errorMessage(error)),
	})

	const addPanel = async (type: PanelType) => {
		setAddOpen(false)
		const names = await queryClient
			.fetchQuery(eventNamesQuery(projectId))
			.catch(() => [])
		setEditPanelId(draft.addPanel(type, names[0]?.name))
	}

	const addRow = () => {
		draft.addRow()
	}

	const { duplicatePanel, renameColumn } = draft
	const panelEditor = useMemo(
		() =>
			editing
				? {
						onEdit: setEditPanelId,
						onDuplicate: duplicatePanel,
						onDelete: setDeleteId,
						onRenameColumn: renameColumn,
					}
				: undefined,
		[editing, duplicatePanel, renameColumn]
	)

	const { setRowCollapsed, renameRow, removeRow } = draft
	const rowEditor = useMemo(
		() =>
			editing
				? {
						onRename: renameRow,
						onDelete: (id: string) => removeRow(id, false),
						onDeleteWithPanels: setDeleteRowId,
					}
				: undefined,
		[editing, renameRow, removeRow]
	)
	const toggleRowHeader = useCallback(
		(id: string, collapsed: boolean) =>
			editing ? setRowCollapsed(id, !collapsed) : toggleRow(id),
		[editing, setRowCollapsed, toggleRow]
	)
	const refreshMs = refreshIntervalMs(refresh)
	const sharedCrosshair = current.sharedCrosshair
	const invalidPanelId = saveError?.panelId
	const renderPanel = useCallback(
		(panel: PanelDefinition) =>
			isRow(panel) ? (
				<DashboardRow
					row={panel}
					collapsed={collapsedRows.has(panel.id)}
					panelCount={memberCounts.get(panel.id) ?? 0}
					onToggle={toggleRowHeader}
					editor={rowEditor}
				/>
			) : (
				<DashboardPanel
					projectId={projectId}
					dashboardId={dashboardId}
					panel={panel}
					timeRange={timeRange}
					variableValues={variableValues}
					refetchIntervalMs={refreshMs}
					sharedCrosshair={sharedCrosshair}
					editor={panelEditor}
					invalid={invalidPanelId === panel.id}
				/>
			),
		[
			collapsedRows,
			memberCounts,
			toggleRowHeader,
			rowEditor,
			projectId,
			dashboardId,
			timeRange,
			variableValues,
			refreshMs,
			sharedCrosshair,
			panelEditor,
			invalidPanelId,
		]
	)

	const deleting = draft.panels.find((panel) => panel.id === deleteId)
	const deletingRow = draft.panels.find(
		(panel) => panel.id === deleteRowId && isRow(panel)
	)
	const editingPanel = draft.panels.find((panel) => panel.id === editPanelId)

	return (
		<>
			<PageToolbar
				start={variables.map((variable) => (
					<VariableCombobox
						key={variable.name}
						projectId={projectId}
						label={variable.label ?? variable.name}
						property={variable.property}
						value={variableValues[variable.name]}
						onValueChange={(next) =>
							editing
								? draft.setVariableValue(variable.name, next)
								: setSearch({ vars: { ...chosen, [variable.name]: next } })
						}
					/>
				))}
			>
				<TimeRangePicker
					range={timeRange}
					onChange={(next) => (editing ? draft.setTime(next) : setSearch(next))}
				/>
				<PanelsRefreshControl
					panelsKey={panelsKey}
					interval={refresh}
					choices={refreshChoices}
					onIntervalChange={(next) =>
						editing ? draft.setRefresh(next) : setSearch({ refresh: next })
					}
				/>
				{editing ? (
					<>
						<Separator orientation="vertical" className="mx-1 h-5" />
						<Button variant="outline" onClick={() => setAddOpen(true)}>
							<PlusIcon />
							Add panel
						</Button>
						<Button variant="outline" onClick={addRow}>
							<RowsIcon />
							Add row
						</Button>
						<Button
							variant="ghost"
							size="icon"
							aria-label="Dashboard settings"
							className="relative"
							onClick={() => setSettingsOpen(true)}
						>
							<SettingsIcon />
							{settingsInvalid && (
								<span className="absolute top-1 right-1 size-2 rounded-full bg-destructive" />
							)}
						</Button>
						<ButtonGroup>
							<Button
								className="px-3"
								disabled={save.isPending}
								onClick={() => save.mutate()}
							>
								{save.isPending ? "Saving…" : "Save"}
							</Button>
							<ButtonGroupSeparator className="bg-primary-foreground/30" />
							<DropdownMenu>
								<DropdownMenuTrigger
									render={
										<Button
											aria-label="More save options"
											className="w-8 px-0 max-md:w-10"
										/>
									}
								>
									<ChevronDownIcon />
								</DropdownMenuTrigger>
								<DropdownMenuContent align="end">
									<DropdownMenuItem
										onClick={() =>
											draft.isDirty ? setDiscardOpen(true) : leaveEditing()
										}
									>
										Discard changes
									</DropdownMenuItem>
								</DropdownMenuContent>
							</DropdownMenu>
						</ButtonGroup>
						<Button
							variant="outline"
							onClick={() =>
								draft.isDirty ? setDiscardOpen(true) : leaveEditing()
							}
						>
							<LogOutIcon />
							Exit edit
						</Button>
					</>
				) : (
					<>
						{editable && (
							<Button
								variant="outline"
								className="max-md:hidden"
								onPointerEnter={preloadEditGrid}
								onFocus={preloadEditGrid}
								onClick={enterEditing}
							>
								<PencilIcon />
								Edit
							</Button>
						)}
					</>
				)}
			</PageToolbar>
			{saveError && (
				<Alert variant="destructive" role="alert">
					<AlertTitle>Could not save</AlertTitle>
					<AlertDescription>{saveError.message}</AlertDescription>
				</Alert>
			)}
			{panels.length === 0 ? (
				<EmptyState
					title="No panels yet"
					description={
						editing
							? "Use Add panel to create one."
							: "This dashboard has nothing to show."
					}
				/>
			) : (
				<DashboardGrid
					panels={gridPanels}
					editing={editing}
					layoutLocked={layoutLocked}
					onLayoutChange={draft.movePanels}
					onRowMove={draft.moveRow}
				>
					{renderPanel}
				</DashboardGrid>
			)}
			<PanelEditorSheet
				projectId={projectId}
				dashboardId={dashboardId}
				panel={editingPanel && !isRow(editingPanel) ? editingPanel : undefined}
				timeRange={timeRange}
				variableNames={variables.map((variable) => variable.name)}
				variableValues={variableValues}
				onApply={draft.updatePanel}
				onClose={() => setEditPanelId(null)}
			/>
			<DashboardSettingsSheet
				open={editing && settingsOpen}
				onOpenChange={setSettingsOpen}
				projectId={projectId}
				dashboardId={dashboardId}
				canRestore={editable}
				content={draft.content}
				onRestored={(restored) => {
					draft.reset(
						contentOf(
							restored.name ?? "",
							parseDashboardDefinition(restored.definition)
						)
					)
					setBaseVersion(restored.version ?? 0)
					setSettingsOpen(false)
				}}
				onSetName={draft.setName}
				onSetTime={draft.setTime}
				onSetRefresh={draft.setRefresh}
				onSetSharedCrosshair={draft.setSharedCrosshair}
				onAddVariable={draft.addVariable}
				onUpdateVariable={draft.updateVariable}
				onDeleteVariable={draft.deleteVariable}
				onUpdatePanel={draft.updatePanel}
				onEditPanel={(id) => {
					setSettingsOpen(false)
					setEditPanelId(id)
				}}
				onDuplicatePanel={draft.duplicatePanel}
				onDeletePanel={setDeleteId}
				onDeleteRow={(id) => draft.removeRow(id, false)}
				onRenameRow={draft.renameRow}
			/>
			<AddPanelDialog
				open={addOpen}
				onOpenChange={setAddOpen}
				onChoose={(type) => void addPanel(type)}
			/>
			<ConfirmDialog
				open={!!deleting}
				onOpenChange={(open) => !open && setDeleteId(null)}
				title="Delete this panel?"
				description={`"${deleting?.title ?? ""}" is removed when you save the dashboard.`}
				confirmLabel="Delete panel"
				destructive
				onConfirm={async () => {
					if (deleting) {
						draft.deletePanel(deleting.id)
					}
				}}
			/>
			<ConfirmDialog
				open={!!deletingRow}
				onOpenChange={(open) => !open && setDeleteRowId(null)}
				title="Delete this row and its panels?"
				description={`"${deletingRow?.title ?? ""}" and every panel under it are removed when you save the dashboard.`}
				confirmLabel="Delete row and panels"
				destructive
				onConfirm={async () => {
					if (deletingRow) {
						draft.removeRow(deletingRow.id, true)
					}
				}}
			/>
			<ConfirmDialog
				open={discardOpen}
				onOpenChange={setDiscardOpen}
				title="Discard your changes?"
				description="Your changes to this dashboard are lost."
				confirmLabel="Discard"
				destructive
				onConfirm={async () => leaveEditing()}
			/>
			<ConfirmDialog
				open={blocker.status === "blocked"}
				onOpenChange={(open) => !open && blocker.reset?.()}
				title="Leave without saving?"
				description="Your changes to this dashboard are lost."
				confirmLabel="Leave"
				destructive
				onConfirm={async () => blocker.proceed?.()}
			/>
			<Dialog open={conflictOpen} onOpenChange={() => {}}>
				<DialogContent showCloseButton={false}>
					<DialogHeader>
						<DialogTitle>This dashboard was changed elsewhere</DialogTitle>
						<DialogDescription>
							Reload the latest version to start from it, or keep editing and
							save over it.
						</DialogDescription>
					</DialogHeader>
					<DialogFooter>
						<Button
							variant="outline"
							disabled={keepEditing.isPending || reloadLatest.isPending}
							onClick={() => keepEditing.mutate()}
						>
							Keep editing
						</Button>
						<Button
							disabled={keepEditing.isPending || reloadLatest.isPending}
							onClick={() => reloadLatest.mutate()}
						>
							Reload latest
						</Button>
					</DialogFooter>
				</DialogContent>
			</Dialog>
		</>
	)
}

type PanelsRefreshControlProps = {
	panelsKey: readonly unknown[]
	interval: string
	choices: string[]
	onIntervalChange: (interval: string) => void
}

/** Owns the fetching count, so the dashboard does not re-render each time a panel starts or finishes loading. */
function PanelsRefreshControl({
	panelsKey,
	interval,
	choices,
	onIntervalChange,
}: PanelsRefreshControlProps) {
	const queryClient = useQueryClient()
	const loadingPanels = useIsFetching({ queryKey: panelsKey })
	return (
		<RefreshControl
			interval={interval}
			choices={choices}
			loading={loadingPanels > 0}
			onRefresh={() =>
				void queryClient.invalidateQueries({ queryKey: panelsKey })
			}
			onIntervalChange={onIntervalChange}
		/>
	)
}
