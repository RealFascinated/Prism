import { pageTitle } from "@/lib/page-title"
import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { NetworkPage } from "@/components/games/minecraft/network/network-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/setup/onboarding-card"
import { ProjectNotFound } from "@/components/shell/project-not-found"
import { ProjectOnboardingGate } from "@/components/project/project-onboarding"
import { ProjectOverview } from "@/components/project/project-overview"
import { projectIsAdmin } from "@/lib/project/entities"
import { guardPackPage } from "@/lib/games/pack-pages"
import { dashboardSearchSchema } from "@/lib/queries/dashboard/dashboard-page"
import { gamePageSearchSchema } from "@/lib/queries/games/game-page"
import { overviewDashboardQuery } from "@/lib/queries/dashboard/dashboards"
import { projectPackQuery } from "@/lib/queries/workspace/packs"
import { prefetchNetworkPage } from "@/lib/queries/games/minecraft-prefetch"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { prefetchProjectOnboarding } from "@/lib/queries/workspace/project-onboarding"
import { useProject } from "@/lib/project/use-project"
import { replaceSearchPatcher } from "@/lib/replace-search"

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
	const setSearch = replaceSearchPatcher(navigate)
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
					onSearchChange={setSearch}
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
				onSearchChange={setSearch}
			/>
		</ProjectOnboardingGate>
	)
}
