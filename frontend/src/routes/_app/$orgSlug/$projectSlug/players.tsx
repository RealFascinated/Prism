import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { PlayersPage } from "@/components/games/minecraft/players-page"
import { projectIsAdmin } from "@/lib/entities"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import {
	type GamePageSearch,
	gamePageSearchSchema,
} from "@/lib/queries/game-page"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/players")({
	validateSearch: gamePageSearchSchema,
	head: () => ({ meta: [{ title: pageTitle("Players") }] }),
	loader: async ({ context }) => {
		await guardPackPage(context.queryClient, context.project.id, "players")
		return { now: Date.now() }
	},
	component: PlayersRoute,
})

function PlayersRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<PlayersPage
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
