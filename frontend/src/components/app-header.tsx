import { useQuery } from "@tanstack/react-query"
import { Link, useMatch, useMatches, useParams } from "@tanstack/react-router"
import { Fragment, type ReactElement } from "react"
import {
	Breadcrumb,
	BreadcrumbItem,
	BreadcrumbLink,
	BreadcrumbList,
	BreadcrumbPage,
	BreadcrumbSeparator,
} from "@/components/ui/breadcrumb"
import { DashboardStarButton } from "@/components/dashboard-star-button"
import { SidebarTrigger } from "@/components/ui/sidebar"
import { dashboardQuery } from "@/lib/queries/dashboards"
import { cn } from "cn"
import { useProject } from "@/lib/use-project"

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
			label: org?.name ?? orgSlug,
			link: <Link to="/$orgSlug" params={{ orgSlug }} />,
		})
	}
	if (projectSlug) {
		crumbs.push({
			key: "project",
			label: project?.name ?? projectSlug,
			link: (
				<Link to="/$orgSlug/$projectSlug" params={{ orgSlug, projectSlug }} />
			),
		})
		if (onDashboard) {
			crumbs.push({ key: "page", label: dashboard.data?.name ?? "Dashboard" })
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
	} else if (orgSlug) {
		crumbs.push({ key: "page", label: onSettings ? "Settings" : "Projects" })
	}

	return (
		<header className="flex h-12 shrink-0 items-center gap-2 border-b bg-background px-3 md:px-4">
			<SidebarTrigger className="-ml-1" />
			<Breadcrumb className="min-w-0 flex-1">
				<BreadcrumbList className="flex-nowrap">
					{crumbs.map((crumb, index) => (
						<Fragment key={crumb.key}>
							{index > 0 && <BreadcrumbSeparator className="max-sm:hidden" />}
							<BreadcrumbItem
								className={cn(
									"min-w-0",
									index < crumbs.length - 1 && "max-sm:hidden"
								)}
							>
								{index === crumbs.length - 1 ? (
									<>
										<BreadcrumbPage className="truncate font-medium">
											{crumb.label}
										</BreadcrumbPage>
										{onDashboard && project?.id && (
											<DashboardStarButton
												projectId={project.id}
												dashboardId={dashboardId}
											/>
										)}
									</>
								) : (
									<BreadcrumbLink className="truncate" render={crumb.link}>
										{crumb.label}
									</BreadcrumbLink>
								)}
							</BreadcrumbItem>
						</Fragment>
					))}
				</BreadcrumbList>
			</Breadcrumb>
		</header>
	)
}
