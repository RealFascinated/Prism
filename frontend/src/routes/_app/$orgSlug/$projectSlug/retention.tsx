import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { RetentionPage } from "@/components/games/minecraft/retention/retention-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/setup/onboarding-card"
import { pageTitle } from "@/lib/page-title"
import { loadPackPage } from "@/lib/games/pack-pages"
import { prefetchRetentionPage } from "@/lib/queries/games/minecraft-prefetch"
import { retentionSearchSchema } from "@/lib/queries/players/retention"
import { replaceSearchPatcher } from "@/lib/replace-search"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/retention")({
	validateSearch: retentionSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Retention") }] }),
	loaderDeps: ({ search }) => search,
	loader: ({ context, deps }) =>
		loadPackPage(context.queryClient, context.project.id, "retention", (now) =>
			prefetchRetentionPage(context.queryClient, context.project.id, deps, now)
		),
	component: RetentionRoute,
})

function RetentionRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	const setSearch = replaceSearchPatcher(navigate)
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<RetentionPage
				projectId={project.id}
				now={now}
				search={search}
				onSearchChange={setSearch}
			/>
		</MinecraftOnboardingGate>
	)
}
