import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { DomainsPage } from "@/components/games/minecraft/domains/domains-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/setup/onboarding-card"
import { projectIsAdmin } from "@/lib/project/entities"
import { pageTitle } from "@/lib/page-title"
import { loadPackPage } from "@/lib/games/pack-pages"
import { gamePageSearchSchema } from "@/lib/queries/games/game-page"
import { prefetchDomainsPage } from "@/lib/queries/games/minecraft-prefetch"
import { replaceSearchPatcher } from "@/lib/replace-search"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/domains")({
	validateSearch: gamePageSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Domains") }] }),
	loaderDeps: ({ search }) => search,
	loader: ({ context, deps }) =>
		loadPackPage(context.queryClient, context.project.id, "domains", (now) =>
			prefetchDomainsPage(context.queryClient, context.project.id, deps, now)
		),
	component: DomainsRoute,
})

function DomainsRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	const setSearch = replaceSearchPatcher(navigate)
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<DomainsPage
				projectId={project.id}
				now={now}
				search={search}
				canEditSettings={projectIsAdmin(project)}
				onSearchChange={setSearch}
			/>
		</MinecraftOnboardingGate>
	)
}
