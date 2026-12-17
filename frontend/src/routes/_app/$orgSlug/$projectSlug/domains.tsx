import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { DomainsPage } from "@/components/games/minecraft/domains-page"
import { projectIsAdmin } from "@/lib/entities"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import {
	type GamePageSearch,
	gamePageSearchSchema,
} from "@/lib/queries/game-page"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/domains")({
	validateSearch: gamePageSearchSchema,
	head: () => ({ meta: [{ title: pageTitle("Domains") }] }),
	loader: async ({ context }) => {
		await guardPackPage(context.queryClient, context.project.id, "domains")
		return { now: Date.now() }
	},
	component: DomainsRoute,
})

function DomainsRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<DomainsPage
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
	)
}
