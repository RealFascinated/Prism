import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { ServersPage } from "@/components/games/minecraft/servers/servers-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/setup/onboarding-card"
import { pageTitle } from "@/lib/page-title"
import { loadPackPage } from "@/lib/games/pack-pages"
import { gamePageSearchSchema } from "@/lib/queries/games/game-page"
import { projectIsAdmin } from "@/lib/project/entities"
import { prefetchServersPage } from "@/lib/queries/games/minecraft-prefetch"
import { replaceSearchPatcher } from "@/lib/replace-search"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/servers/")({
	validateSearch: gamePageSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Servers") }] }),
	loaderDeps: ({ search }) => search,
	loader: ({ context, deps }) =>
		loadPackPage(context.queryClient, context.project.id, "servers", (now) =>
			prefetchServersPage(context.queryClient, context.project.id, deps, now)
		),
	component: ServersRoute,
})

function ServersRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	const setSearch = replaceSearchPatcher(navigate)
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<ServersPage
				projectId={project.id}
				now={now}
				search={search}
				canEditSettings={projectIsAdmin(project)}
				onSearchChange={setSearch}
			/>
		</MinecraftOnboardingGate>
	)
}
