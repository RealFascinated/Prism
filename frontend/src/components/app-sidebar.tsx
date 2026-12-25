import { PrismLogo } from "@/components/prism-logo"
import { useQueryClient, useSuspenseQuery } from "@tanstack/react-query"
import {
	Link,
	useMatch,
	useMatchRoute,
	useNavigate,
	useParams,
	useRouterState,
} from "@tanstack/react-router"
import {
	ActivityIcon,
	ChartLineIcon,
	FolderKanbanIcon,
	GaugeIcon,
	LayoutDashboardIcon,
	MoreHorizontalIcon,
	PencilIcon,
	PlusIcon,
	SettingsIcon,
	StarIcon,
	Trash2Icon,
} from "lucide-react"
import { memo, useEffect, useState } from "react"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { DashboardFormDialog } from "@/components/dashboard-form-dialog"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import { CreateDashboardDialog } from "@/components/create-dashboard-dialog"
import { ServerSoftwareIcon } from "@/components/games/minecraft/server-software-icon"
import { shortId } from "@/components/games/minecraft/server-labels"
import { projectCanEditDashboards } from "@/lib/entities"
import { findPackPage } from "@/lib/pack-pages"
import {
	projectPackQuery,
	projectTypeLabel,
	projectTypesQuery,
} from "@/lib/queries/packs"
import { isDeletedServer } from "@/lib/queries/server-deletion"
import { minecraftServersQuery } from "@/lib/queries/servers"
import { useSelectedProject } from "@/lib/selected-project"
import { ProjectSwitcher } from "@/components/project-switcher"
import {
	Sidebar,
	SidebarContent,
	SidebarFooter,
	SidebarGroup,
	SidebarGroupAction,
	SidebarGroupContent,
	SidebarGroupLabel,
	SidebarHeader,
	SidebarMenu,
	SidebarMenuAction,
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarRail,
	useSidebar,
} from "@/components/ui/sidebar"
import { UserMenu } from "@/components/user-menu"
import {
	type DashboardSummary,
	deleteDashboard,
	sortDashboards,
	updateDashboardDetails,
} from "@/lib/dashboards"
import { dashboardsQuery } from "@/lib/queries/dashboards"
import { useStarDashboard } from "@/lib/use-dashboard-actions"
import { queryKeys } from "@/lib/queries/keys"

type DashboardMenuItemProps = {
	dashboard: DashboardSummary
	active: boolean
	orgSlug: string
	projectSlug: string
	canCreate: boolean
	onRename: (dashboard: DashboardSummary) => void
	onDelete: (dashboard: DashboardSummary) => void
	onToggleStar: (input: { dashboardId: string; starred: boolean }) => void
}

const DashboardMenuItem = memo(function SidebarDashboardItem({
	dashboard,
	active,
	orgSlug,
	projectSlug,
	canCreate,
	onRename,
	onDelete,
	onToggleStar,
}: DashboardMenuItemProps) {
	return (
		<SidebarMenuItem>
			<SidebarMenuButton
				isActive={active}
				tooltip={dashboard.name}
				render={
					<Link
						to="/$orgSlug/$projectSlug/dashboards/$dashboardId"
						params={{
							orgSlug,
							projectSlug,
							dashboardId: dashboard.id,
						}}
					/>
				}
			>
				{dashboard.starred ? (
					<StarIcon className="fill-current" />
				) : (
					<LayoutDashboardIcon />
				)}
				<span>{dashboard.name}</span>
			</SidebarMenuButton>
			{canCreate && (
				<DropdownMenu>
					<DropdownMenuTrigger
						render={
							<SidebarMenuAction
								showOnHover
								aria-label={`Actions for ${dashboard.name}`}
							/>
						}
					>
						<MoreHorizontalIcon />
					</DropdownMenuTrigger>
					<DropdownMenuContent side="right" align="start">
						<DropdownMenuItem onClick={() => onRename(dashboard)}>
							<PencilIcon />
							Rename
						</DropdownMenuItem>
						<DropdownMenuItem
							onClick={() =>
								onToggleStar({
									dashboardId: dashboard.id,
									starred: !dashboard.starred,
								})
							}
						>
							<StarIcon />
							{dashboard.starred ? "Unstar" : "Star"}
						</DropdownMenuItem>
						<DropdownMenuSeparator />
						<DropdownMenuItem
							variant="destructive"
							onClick={() => onDelete(dashboard)}
						>
							<Trash2Icon />
							Delete
						</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
			)}
		</SidebarMenuItem>
	)
})

type DashboardsGroupProps = {
	orgSlug: string
	projectSlug: string
	projectId: string
	canCreate: boolean
}

function DashboardsGroup({
	orgSlug,
	projectSlug,
	projectId,
	canCreate,
}: DashboardsGroupProps) {
	const dashboards = useSuspenseQuery(dashboardsQuery(projectId))
	const { dashboardId } = useParams({ strict: false })
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const star = useStarDashboard(projectId)
	const [createOpen, setCreateOpen] = useState(false)
	const [renaming, setRenaming] = useState<DashboardSummary>()
	const [deleting, setDeleting] = useState<DashboardSummary>()
	const refresh = () =>
		queryClient.invalidateQueries({
			queryKey: queryKeys.dashboards(projectId),
		})
	const sorted = sortDashboards(dashboards.data)

	return (
		<SidebarGroup>
			<SidebarGroupLabel>Dashboards</SidebarGroupLabel>
			{canCreate && (
				<SidebarGroupAction
					aria-label="New dashboard"
					onClick={() => setCreateOpen(true)}
				>
					<PlusIcon />
				</SidebarGroupAction>
			)}
			<SidebarGroupContent>
				<SidebarMenu>
					{sorted.length === 0 && (
						<li className="px-2 py-1.5 text-[13px] text-muted-foreground group-data-[collapsible=icon]:hidden">
							No dashboards yet
						</li>
					)}
					{sorted.map((dashboard) => (
						<DashboardMenuItem
							key={dashboard.id}
							dashboard={dashboard}
							active={dashboard.id === dashboardId}
							orgSlug={orgSlug}
							projectSlug={projectSlug}
							canCreate={canCreate}
							onRename={setRenaming}
							onDelete={setDeleting}
							onToggleStar={star.mutate}
						/>
					))}
				</SidebarMenu>
			</SidebarGroupContent>
			<CreateDashboardDialog
				open={createOpen}
				onOpenChange={setCreateOpen}
				orgSlug={orgSlug}
				projectSlug={projectSlug}
				projectId={projectId}
			/>
			<DashboardFormDialog
				open={!!renaming}
				onOpenChange={(next) => !next && setRenaming(undefined)}
				title="Rename dashboard"
				description="Change the name."
				submitLabel="Save"
				initialValues={{ name: renaming?.name ?? "" }}
				onSubmit={async (values) => {
					await updateDashboardDetails(projectId, renaming!.id, values)
					await refresh()
				}}
			/>
			<ConfirmDialog
				open={!!deleting}
				onOpenChange={(next) => !next && setDeleting(undefined)}
				title="Delete this dashboard?"
				description={`“${deleting?.name ?? ""}” will be deleted for everyone in this project.`}
				confirmLabel="Delete dashboard"
				destructive
				onConfirm={async () => {
					const deletedId = deleting!.id
					await deleteDashboard(projectId, deletedId)
					await refresh()
					if (deletedId === dashboardId) {
						await navigate({
							to: "/$orgSlug/$projectSlug",
							params: { orgSlug, projectSlug },
						})
					}
				}}
			/>
		</SidebarGroup>
	)
}

type PackPagesGroupProps = {
	orgSlug: string
	projectSlug: string
	projectId: string
}

function MinecraftServerLinks({
	orgSlug,
	projectSlug,
	projectId,
}: PackPagesGroupProps) {
	const { data } = useSuspenseQuery(minecraftServersQuery(projectId, false))
	const { serverId } = useParams({ strict: false })
	const servers = data.filter((server) => !isDeletedServer(server))
	if (!servers.length) {
		return null
	}

	const names = new Set<string>()
	const duplicates = new Set<string>()
	for (const server of servers) {
		if (names.has(server.name)) {
			duplicates.add(server.name)
		}
		names.add(server.name)
	}

	return (
		<SidebarMenu
			className="gap-0 group-data-[collapsible=icon]:hidden"
			aria-label="Minecraft servers"
		>
			{servers.map((server) => {
				const label = duplicates.has(server.name)
					? `${server.name} · ${shortId(server.id)}`
					: server.name
				return (
					<SidebarMenuItem
						key={server.id}
						className="pt-0.5 pl-8 before:absolute before:top-[calc(50%-5px)] before:bottom-0 before:left-4 before:border-l before:border-sidebar-foreground/20 after:absolute after:top-0 after:left-4 after:h-[calc(50%+1px)] after:w-3 after:rounded-bl-md after:border-b after:border-l after:border-sidebar-foreground/20 last:before:hidden"
					>
						<SidebarMenuButton
							isActive={serverId === server.id}
							title={label}
							render={
								<Link
									to="/$orgSlug/$projectSlug/servers/$serverId"
									params={{ orgSlug, projectSlug, serverId: server.id }}
								/>
							}
						>
							<ServerSoftwareIcon software={server.software} />
							<span>{label}</span>
						</SidebarMenuButton>
					</SidebarMenuItem>
				)
			})}
		</SidebarMenu>
	)
}

/** The curated pages the project's pack lists, in the order the pack gives them, under the pack's name. */
function PackPagesGroup({
	orgSlug,
	projectSlug,
	projectId,
}: PackPagesGroupProps) {
	const { data: pack } = useSuspenseQuery(projectPackQuery(projectId))
	const { data: projectTypes } = useSuspenseQuery(projectTypesQuery)
	const matchRoute = useMatchRoute()
	const pages = pack.pages.flatMap((id) => {
		const page = findPackPage(pack.type, id)
		return page ? [page] : []
	})

	if (pages.length === 0) {
		return null
	}
	return (
		<SidebarGroup>
			<SidebarGroupLabel>
				{projectTypeLabel(projectTypes, pack.type)}
			</SidebarGroupLabel>
			<SidebarGroupContent>
				<SidebarMenu>
					{pages.map((page) => {
						const Icon = page.icon
						return (
							<li key={page.id} className="min-w-0">
								<SidebarMenuButton
									isActive={
										!!matchRoute({
											to: page.to,
											params: { orgSlug, projectSlug },
										})
									}
									tooltip={page.label}
									render={
										<Link to={page.to} params={{ orgSlug, projectSlug }} />
									}
								>
									<Icon />
									<span>{page.label}</span>
								</SidebarMenuButton>
								{page.to === "/$orgSlug/$projectSlug/servers" && (
									<MinecraftServerLinks
										orgSlug={orgSlug}
										projectSlug={projectSlug}
										projectId={projectId}
									/>
								)}
							</li>
						)
					})}
				</SidebarMenu>
			</SidebarGroupContent>
		</SidebarGroup>
	)
}

type OverviewItemProps = {
	orgSlug: string
	projectSlug: string
	projectId: string
	/** The project root route is the current page. */
	rootActive: boolean
	/** The overview route is the current page. */
	overviewActive: boolean
}

/**
 * The Overview entry of the Project group. A project whose pack opens on the Network page keeps its
 * generic overview on its own route, so Overview links there; every other project keeps the root.
 */
function OverviewItem({
	orgSlug,
	projectSlug,
	projectId,
	rootActive,
	overviewActive,
}: OverviewItemProps) {
	const { data: pack } = useSuspenseQuery(projectPackQuery(projectId))
	const networkRoot = pack.pages.includes("network")
	const overviewLink = networkRoot ? (
		<Link
			to="/$orgSlug/$projectSlug/overview"
			params={{ orgSlug, projectSlug }}
		/>
	) : (
		<Link to="/$orgSlug/$projectSlug" params={{ orgSlug, projectSlug }} />
	)
	return (
		<SidebarMenuItem>
			<SidebarMenuButton
				isActive={overviewActive || rootActive}
				tooltip="Overview"
				render={overviewLink}
			>
				<ActivityIcon />
				<span>Overview</span>
			</SidebarMenuButton>
		</SidebarMenuItem>
	)
}

type AppSidebarProps = {
	displayName: string
	email: string
	isInstanceAdmin: boolean
}

export function AppSidebar({
	displayName,
	email,
	isInstanceAdmin,
}: AppSidebarProps) {
	const { org, orgSlug, project, projectSlug, routeProjectSlug } =
		useSelectedProject()
	const onOrgProjects = useMatch({
		from: "/_app/$orgSlug/",
		shouldThrow: false,
	})
	const onProjectOverview = useMatch({
		from: "/_app/$orgSlug/$projectSlug/",
		shouldThrow: false,
	})
	const onOverviewRoute = useMatch({
		from: "/_app/$orgSlug/$projectSlug/overview",
		shouldThrow: false,
	})
	const onMetricList = useMatch({
		from: "/_app/$orgSlug/$projectSlug/metrics/",
		shouldThrow: false,
	})
	const onMetricDetail = useMatch({
		from: "/_app/$orgSlug/$projectSlug/metrics/$metric",
		shouldThrow: false,
	})
	const onProjectSettings = useMatch({
		from: "/_app/$orgSlug/$projectSlug/settings",
		shouldThrow: false,
	})
	const onOrgSettings = useMatch({
		from: "/_app/$orgSlug/settings",
		shouldThrow: false,
	})
	const onAdminOverview = useMatch({
		from: "/_app/admin/",
		shouldThrow: false,
	})
	const onAdminMetrics = useMatch({
		from: "/_app/admin/metrics",
		shouldThrow: false,
	})

	const { isMobile, setOpenMobile } = useSidebar()
	const pathname = useRouterState({
		select: (state) => state.location.pathname,
	})
	useEffect(() => {
		if (isMobile) {
			setOpenMobile(false)
		}
	}, [pathname, isMobile, setOpenMobile])

	return (
		<Sidebar collapsible="icon">
			<SidebarHeader>
				<Link
					to="/"
					className="flex items-center px-2 py-1 group-data-[collapsible=icon]:justify-center group-data-[collapsible=icon]:px-0"
				>
					<PrismLogo />
				</Link>
				<ProjectSwitcher />
			</SidebarHeader>
			<SidebarContent>
				{org && project && (
					<SidebarGroup>
						<SidebarGroupLabel>Project</SidebarGroupLabel>
						<SidebarGroupContent>
							<SidebarMenu>
								<OverviewItem
									orgSlug={orgSlug}
									projectSlug={projectSlug}
									projectId={project.id}
									rootActive={!!routeProjectSlug && !!onProjectOverview}
									overviewActive={!!routeProjectSlug && !!onOverviewRoute}
								/>
								<SidebarMenuItem>
									<SidebarMenuButton
										isActive={
											!!routeProjectSlug && (!!onMetricList || !!onMetricDetail)
										}
										tooltip="Metrics"
										render={
											<Link
												to="/$orgSlug/$projectSlug/metrics"
												params={{ orgSlug, projectSlug }}
											/>
										}
									>
										<ChartLineIcon />
										<span>Metrics</span>
									</SidebarMenuButton>
								</SidebarMenuItem>
								<SidebarMenuItem>
									<SidebarMenuButton
										isActive={!!routeProjectSlug && !!onProjectSettings}
										tooltip="Settings"
										render={
											<Link
												to="/$orgSlug/$projectSlug/settings"
												params={{ orgSlug, projectSlug }}
											/>
										}
									>
										<SettingsIcon />
										<span>Settings</span>
									</SidebarMenuButton>
								</SidebarMenuItem>
							</SidebarMenu>
						</SidebarGroupContent>
					</SidebarGroup>
				)}
				{org && project && (
					<PackPagesGroup
						orgSlug={orgSlug}
						projectSlug={projectSlug}
						projectId={project.id}
					/>
				)}
				{org && project && (
					<DashboardsGroup
						orgSlug={orgSlug}
						projectSlug={projectSlug}
						projectId={project.id}
						canCreate={projectCanEditDashboards(project) && !project.archivedAt}
					/>
				)}
				{org && (
					<SidebarGroup>
						<SidebarGroupLabel>Organisation</SidebarGroupLabel>
						<SidebarGroupContent>
							<SidebarMenu>
								<SidebarMenuItem>
									<SidebarMenuButton
										isActive={!!onOrgProjects}
										tooltip="Projects"
										render={<Link to="/$orgSlug" params={{ orgSlug }} />}
									>
										<FolderKanbanIcon />
										<span>Projects</span>
									</SidebarMenuButton>
								</SidebarMenuItem>
								<SidebarMenuItem>
									<SidebarMenuButton
										isActive={!!onOrgSettings}
										tooltip="Organisation settings"
										render={
											<Link to="/$orgSlug/settings" params={{ orgSlug }} />
										}
									>
										<SettingsIcon />
										<span>Settings</span>
									</SidebarMenuButton>
								</SidebarMenuItem>
							</SidebarMenu>
						</SidebarGroupContent>
					</SidebarGroup>
				)}
				{isInstanceAdmin && (
					<SidebarGroup>
						<SidebarGroupLabel>Admin</SidebarGroupLabel>
						<SidebarGroupContent>
							<SidebarMenu>
								<SidebarMenuItem>
									<SidebarMenuButton
										isActive={!!onAdminOverview}
										tooltip="Overview"
										render={<Link to="/admin" />}
									>
										<ActivityIcon />
										<span>Overview</span>
									</SidebarMenuButton>
								</SidebarMenuItem>
								<SidebarMenuItem>
									<SidebarMenuButton
										isActive={!!onAdminMetrics}
										tooltip="Metrics"
										render={<Link to="/admin/metrics" />}
									>
										<GaugeIcon />
										<span>Metrics</span>
									</SidebarMenuButton>
								</SidebarMenuItem>
							</SidebarMenu>
						</SidebarGroupContent>
					</SidebarGroup>
				)}
			</SidebarContent>
			<SidebarFooter>
				<UserMenu displayName={displayName} email={email} />
			</SidebarFooter>
			<SidebarRail />
		</Sidebar>
	)
}
