import { useQuery } from "@tanstack/react-query"
import { Link, useMatch, useMatches, useParams } from "@tanstack/react-router"
import { Fragment, type ReactElement } from "react"
import {
	Breadcrumb,
	BreadcrumbItem,
	BreadcrumbLink,
	BreadcrumbList,
	BreadcrumbSeparator,
} from "@/components/ui/breadcrumb"
import { DashboardStarButton } from "@/components/dashboard/dashboard-star-button"
import { SidebarTrigger } from "@/components/ui/sidebar"
import { dashboardQuery } from "@/lib/queries/dashboard/dashboards"
import { cn } from "cn"
import { useProject } from "@/lib/project/use-project"

export function AppHeader() {
	const {
		orgSlug = "",
		projectSlug = "",
		dashboardId = "",
	} = useParams({ strict: false })
	const { org, project } = useProject(orgSlug, projectSlug)
	const onProjectSettings = useMatch({
		from: "/_app/$orgSlug/$projectSlug/settings",
		shouldThrow: false,
	})
	const onDashboard = useMatch({
		from: "/_app/$orgSlug/$projectSlug/dashboards/$dashboardId",
		shouldThrow: false,
	})
	const onPlayer = useMatch({
		from: "/_app/$orgSlug/$projectSlug/players/$actorId",
		shouldThrow: false,
	})
	const onServer = useMatch({
		from: "/_app/$orgSlug/$projectSlug/servers/$serverId",
		shouldThrow: false,
	})
	const onMetricsList = useMatch({
		from: "/_app/$orgSlug/$projectSlug/metrics/",
		shouldThrow: false,
	})
	const onMetricDetail = useMatch({
		from: "/_app/$orgSlug/$projectSlug/metrics/$metric",
		shouldThrow: false,
	})
	const dashboard = useQuery({
		...dashboardQuery(project?.id ?? "", dashboardId),
		enabled: !!project?.id && !!onDashboard,
	})
	const onOrgSettings = useMatch({
		from: "/_app/$orgSlug/settings",
		shouldThrow: false,
	})
	const onSettings = !!onProjectSettings || !!onOrgSettings
	const packPageLabel = useMatches({
		select: (matches) =>
			matches
				.map(
					(match) =>
						(match.loaderData as { packPage?: string } | undefined)?.packPage
				)
				.filter((label) => label !== undefined)
				.at(-1),
	})
	const onAdminOverview = useMatch({
		from: "/_app/admin/",
		shouldThrow: false,
	})
	const onAdminMetrics = useMatch({
		from: "/_app/admin/metrics",
		shouldThrow: false,
	})
	const onAccount = useMatch({ from: "/_app/account", shouldThrow: false })
	const onAccessTokens = useMatch({
		from: "/_app/access-tokens",
		shouldThrow: false,
	})

	const crumbs: { key: string; label: string; link?: ReactElement }[] = []
	if (onAdminOverview) {
		crumbs.push(
			{ key: "section", label: "Admin" },
			{ key: "page", label: "Overview" }
		)
	} else if (onAdminMetrics) {
		crumbs.push(
			{ key: "section", label: "Admin" },
			{ key: "page", label: "Metrics" }
		)
	} else if (onAccessTokens) {
		crumbs.push(
			{ key: "section", label: "Account" },
			{ key: "page", label: "Access tokens" }
		)
	} else if (onAccount) {
		crumbs.push(
			{ key: "section", label: "Account" },
			{ key: "page", label: "Security" }
		)
	} else if (orgSlug) {
		crumbs.push({
			key: "org",
			label: org?.name ?? "Organisation not found",
			link: org && <Link to="/$orgSlug" params={{ orgSlug }} />,
		})
	}
	if (org && projectSlug && !project) {
		crumbs.push({ key: "page", label: "Project not found" })
	} else if (org && project) {
		crumbs.push({
			key: "project",
			label: project.name,
			link: (
				<Link to="/$orgSlug/$projectSlug" params={{ orgSlug, projectSlug }} />
			),
		})
		if (onDashboard) {
			crumbs.push({ key: "page", label: dashboard.data?.name ?? "Dashboard" })
		} else if (onPlayer) {
			crumbs.push(
				{
					key: "section",
					label: "Players",
					link: (
						<Link
							to="/$orgSlug/$projectSlug/players"
							params={{ orgSlug, projectSlug }}
						/>
					),
				},
				{ key: "page", label: onPlayer.loaderData?.name ?? "Player profile" }
			)
		} else if (onServer) {
			crumbs.push(
				{
					key: "section",
					label: "Servers",
					link: (
						<Link
							to="/$orgSlug/$projectSlug/servers"
							params={{ orgSlug, projectSlug }}
						/>
					),
				},
				{ key: "page", label: onServer.loaderData?.name ?? "Server" }
			)
		} else if (onMetricDetail) {
			crumbs.push(
				{
					key: "section",
					label: "Metrics",
					link: (
						<Link
							to="/$orgSlug/$projectSlug/metrics"
							params={{ orgSlug, projectSlug }}
						/>
					),
				},
				{ key: "page", label: onMetricDetail.params.metric }
			)
		} else if (onMetricsList) {
			crumbs.push({ key: "page", label: "Metrics" })
		} else {
			crumbs.push({
				key: "page",
				label: onSettings ? "Settings" : (packPageLabel ?? "Overview"),
			})
		}
	} else if (org) {
		crumbs.push({ key: "page", label: onSettings ? "Settings" : "Projects" })
	}

	const currentIndex = crumbs.length - 1
	const parentCrumb = crumbs
		.slice(0, currentIndex)
		.filter((crumb) => crumb.link)
		.at(-1)
	const parentIndex = parentCrumb ? crumbs.indexOf(parentCrumb) : -1

	return (
		<header className="flex h-12 shrink-0 items-center gap-2 border-b bg-background px-3 md:px-4">
			<SidebarTrigger className="-ml-1" />
			<Breadcrumb className="min-w-0 flex-1">
				<BreadcrumbList className="flex-nowrap">
					{crumbs.map((crumb, index) => (
						<Fragment key={crumb.key}>
							{index > 0 && (
								<BreadcrumbSeparator
									className={cn(
										"shrink-0",
										(index !== currentIndex || parentIndex < 0) &&
											"max-sm:hidden"
									)}
								/>
							)}
							<BreadcrumbItem
								className={cn(
									"min-w-0",
									index !== currentIndex &&
										index !== parentIndex &&
										"max-sm:hidden",
									index === parentIndex && "max-sm:max-w-[40%] max-sm:shrink-0"
								)}
							>
								{index === currentIndex ? (
									<>
										<span
											aria-current="page"
											className="truncate font-medium text-foreground"
										>
											{crumb.label}
										</span>
										{dashboard.data && project?.id && (
											<DashboardStarButton
												projectId={project.id}
												dashboardId={dashboardId}
											/>
										)}
									</>
								) : crumb.link ? (
									<BreadcrumbLink className="truncate" render={crumb.link}>
										{crumb.label}
									</BreadcrumbLink>
								) : (
									<span className="truncate">{crumb.label}</span>
								)}
							</BreadcrumbItem>
						</Fragment>
					))}
				</BreadcrumbList>
			</Breadcrumb>
		</header>
	)
}
