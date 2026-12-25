import { pageTitle } from "@/lib/page-title"
import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { NetworkPage } from "@/components/games/minecraft/network-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/onboarding-card"
import { ProjectNotFound } from "@/components/project-not-found"
import { ProjectOnboardingGate } from "@/components/project-onboarding"
import { ProjectOverview } from "@/components/project-overview"
import { projectIsAdmin } from "@/lib/entities"
import type { DashboardViewSearch } from "@/lib/dashboards"
import { guardPackPage } from "@/lib/pack-pages"
import { dashboardSearchSchema } from "@/lib/queries/dashboard-page"
import {
	type GamePageSearch,
	gamePageSearchSchema,
} from "@/lib/queries/game-page"
import { overviewDashboardQuery } from "@/lib/queries/dashboards"
import { projectPackQuery } from "@/lib/queries/packs"
import { prefetchNetworkPage } from "@/lib/queries/minecraft-prefetch"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { prefetchProjectOnboarding } from "@/lib/queries/project-onboarding"
import { useProject } from "@/lib/use-project"

/**
 * The project root takes the dashboard view state and the Network page's server filter and
 * comparison, since the same URL serves either page depending on the project's pack.
 */
const projectRootSearchSchema = dashboardSearchSchema.extend(
	gamePageSearchSchema.pick({ server: true, compare: true }).shape
)

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/")({
	validateSearch: projectRootSearchSchema,
	staticData: { fullWidth: true },
	loaderDeps: ({ search }) => search,
	loader: async ({ context, deps }) => {
		const pack = await context.queryClient.ensureQueryData(
			projectPackQuery(context.project.id)
		)
		const now = Date.now()
		if (pack.pages.includes("network")) {
			const packPage = await guardPackPage(
				context.queryClient,
				context.project.id,
				"network"
			)
			await prefetchPageData([
				prefetchNetworkPage(context.queryClient, context.project.id, deps, now),
			])
			return { now, packPage: packPage.label, network: true }
		}
		await prefetchPageData([
			context.queryClient.prefetchQuery(
				overviewDashboardQuery(context.project.id)
			),
			prefetchProjectOnboarding(context.queryClient, context.project.id),
		])
		return { now, network: false }
	},
	component: ProjectPage,
	head: ({ match, loaderData }) => ({
		meta: [
			{
				title: pageTitle(
					`${loaderData?.packPage ?? "Overview"} · ${match.context.project.name}`
				),
			},
		],
	}),
})

function ProjectPage() {
	const { orgSlug, projectSlug } = Route.useParams()
	const { now, network } = Route.useLoaderData()
	const search = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const { project } = useProject(orgSlug, projectSlug)

	if (!project) {
		return <ProjectNotFound />
	}
	if (network) {
		return (
			<MinecraftOnboardingGate projectId={project.id}>
				<NetworkPage
					projectId={project.id}
					now={now}
					search={search}
					canEditSettings={projectIsAdmin(project)}
					onSearchChange={(patch: Partial<GamePageSearch>) =>
						void navigate({
							search: (previous) => ({ ...previous, ...patch }),
							replace: true,
						})
					}
				/>
			</MinecraftOnboardingGate>
		)
	}
	return (
		<ProjectOnboardingGate
			projectId={project.id}
			orgSlug={orgSlug}
			projectSlug={projectSlug}
		>
			<ProjectOverview
				projectId={project.id}
				now={now}
				search={search}
				onSearchChange={(patch: Partial<DashboardViewSearch>) =>
					void navigate({
						search: (previous) => ({ ...previous, ...patch }),
						replace: true,
					})
				}
			/>
		</ProjectOnboardingGate>
	)
}
