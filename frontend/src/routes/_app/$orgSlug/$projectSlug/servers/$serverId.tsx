import { createFileRoute, notFound, useNavigate } from "@tanstack/react-router"
import { z } from "zod"
import { ServerDetail } from "@/components/games/minecraft/server-detail"
import { projectIsAdmin } from "@/lib/entities"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import {
	type GamePageSearch,
	gamePageSearchSchema,
} from "@/lib/queries/game-page"
import { prefetchServerDetailPage } from "@/lib/queries/minecraft-prefetch"

/** The server IDs are UUIDs; any other path segment is not a server of this project. */
const serverIdSchema = z.uuid()

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/servers/$serverId"
)({
	validateSearch: gamePageSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Server") }] }),
	loaderDeps: ({ search }) => search,
	loader: async ({ context, params, deps }) => {
		if (!serverIdSchema.safeParse(params.serverId).success) {
			throw notFound()
		}
		const now = Date.now()
		const packPage = await guardPackPage(
			context.queryClient,
			context.project.id,
			"servers"
		)
		await prefetchServerDetailPage(
			context.queryClient,
			context.project.id,
			params.serverId,
			deps,
			now
		)
		return { now, packPage: packPage.label }
	},
	component: ServerDetailRoute,
})

function ServerDetailRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { serverId } = Route.useParams()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<ServerDetail
			projectId={project.id}
			now={now}
			search={search}
			canEditSettings={projectIsAdmin(project)}
			serverId={serverId}
			onSearchChange={(patch: Partial<GamePageSearch>) =>
				void navigate({
					search: (previous) => ({ ...previous, ...patch }),
					replace: true,
				})
			}
		/>
	)
}
