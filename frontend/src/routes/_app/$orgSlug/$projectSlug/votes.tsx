import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { VotesPage } from "@/components/games/minecraft/votes-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/onboarding-card"
import { projectIsAdmin } from "@/lib/entities"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import { prefetchVotesPage } from "@/lib/queries/minecraft-prefetch"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { type VotesSearch, votesSearchSchema } from "@/lib/queries/votes"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/votes")({
	validateSearch: votesSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Votes") }] }),
	loaderDeps: ({ search }) => search,
	loader: async ({ context, deps }) => {
		const now = Date.now()
		const packPage = await guardPackPage(
			context.queryClient,
			context.project.id,
			"votes"
		)
		await prefetchPageData([
			prefetchVotesPage(context.queryClient, context.project.id, deps, now),
		])
		return { now, packPage: packPage.label }
	},
	component: VotesRoute,
})

function VotesRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<VotesPage
				projectId={project.id}
				now={now}
				search={search}
				canEditSettings={projectIsAdmin(project) && !project.archivedAt}
				onSearchChange={(patch: Partial<VotesSearch>) =>
					void navigate({
						search: (previous) => ({ ...previous, ...patch }),
						replace: true,
					})
				}
			/>
		</MinecraftOnboardingGate>
	)
}
