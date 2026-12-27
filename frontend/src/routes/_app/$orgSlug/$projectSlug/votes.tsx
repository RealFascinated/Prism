import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { VotesPage } from "@/components/games/minecraft/votes/votes-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/setup/onboarding-card"
import { projectIsAdmin } from "@/lib/project/entities"
import { pageTitle } from "@/lib/page-title"
import { loadPackPage } from "@/lib/games/pack-pages"
import { prefetchVotesPage } from "@/lib/queries/games/minecraft-prefetch"
import { votesSearchSchema } from "@/lib/queries/servers/votes"
import { replaceSearchPatcher } from "@/lib/replace-search"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/votes")({
	validateSearch: votesSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Votes") }] }),
	loaderDeps: ({ search }) => search,
	loader: ({ context, deps }) =>
		loadPackPage(context.queryClient, context.project.id, "votes", (now) =>
			prefetchVotesPage(context.queryClient, context.project.id, deps, now)
		),
	component: VotesRoute,
})

function VotesRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	const setSearch = replaceSearchPatcher(navigate)
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<VotesPage
				projectId={project.id}
				now={now}
				search={search}
				canEditSettings={projectIsAdmin(project) && !project.archivedAt}
				onSearchChange={setSearch}
			/>
		</MinecraftOnboardingGate>
	)
}
