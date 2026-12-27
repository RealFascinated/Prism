import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { PlayersPage } from "@/components/games/minecraft/players/players-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/setup/onboarding-card"
import { projectIsAdmin } from "@/lib/project/entities"
import { pageTitle } from "@/lib/page-title"
import { loadPackPage } from "@/lib/games/pack-pages"
import { gamePageSearchSchema } from "@/lib/queries/games/game-page"
import { prefetchPlayersPage } from "@/lib/queries/games/minecraft-prefetch"
import { replaceSearchPatcher } from "@/lib/replace-search"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/players/")({
	validateSearch: gamePageSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Players") }] }),
	loaderDeps: ({ search }) => search,
	loader: ({ context, deps }) =>
		loadPackPage(context.queryClient, context.project.id, "players", (now) =>
			prefetchPlayersPage(context.queryClient, context.project.id, deps, now)
		),
	component: PlayersRoute,
})

function PlayersRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	const setSearch = replaceSearchPatcher(navigate)
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<PlayersPage
				projectId={project.id}
				now={now}
				search={search}
				canEditSettings={projectIsAdmin(project)}
				onSearchChange={setSearch}
			/>
		</MinecraftOnboardingGate>
	)
}
