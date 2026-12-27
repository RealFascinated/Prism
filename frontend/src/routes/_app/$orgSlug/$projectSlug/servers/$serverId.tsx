import {
	Link,
	createFileRoute,
	notFound,
	useNavigate,
} from "@tanstack/react-router"
import { EntityNotFound } from "@/components/shared/empty-state"
import { NotFoundPage } from "@/components/shell/error-page"
import { ensureAllMinecraftServers } from "@/lib/queries/servers/servers"
import { z } from "zod"
import { ServerDetail } from "@/components/games/minecraft/servers/server-detail"
import { projectIsAdmin } from "@/lib/project/entities"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/games/pack-pages"
import { gamePageSearchSchema } from "@/lib/queries/games/game-page"
import { prefetchServerDetailPage } from "@/lib/queries/games/minecraft-prefetch"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { replaceSearchPatcher } from "@/lib/replace-search"

/** The server IDs are UUIDs; any other path segment is not a server of this project. */
const serverIdSchema = z.uuid()

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/servers/$serverId"
)({
	validateSearch: gamePageSearchSchema,
	staticData: { fullWidth: true },
	loaderDeps: ({ search }) => search,
	loader: async ({ context, params, deps }) => {
		const now = Date.now()
		await guardPackPage(context.queryClient, context.project.id, "servers")
		if (!serverIdSchema.safeParse(params.serverId).success) {
			throw notFound({ data: "server" })
		}
		const servers = await ensureAllMinecraftServers(
			context.queryClient,
			context.project.id
		)
		const server = servers.find((candidate) => candidate.id === params.serverId)
		if (!server) {
			throw notFound({ data: "server" })
		}
		await prefetchPageData([
			prefetchServerDetailPage(
				context.queryClient,
				context.project.id,
				params.serverId,
				deps,
				now
			),
		])
		return { now, name: server.name }
	},
	notFoundComponent: ({ data }) =>
		data === "server" ? <ServerNotFound /> : <NotFoundPage />,
	component: ServerDetailRoute,
	head: ({ loaderData }) => ({
		meta: [{ title: pageTitle(loaderData?.name ?? "Server not found") }],
	}),
})

function ServerDetailRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { serverId } = Route.useParams()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	const setSearch = replaceSearchPatcher(navigate)
	return (
		<ServerDetail
			projectId={project.id}
			now={now}
			search={search}
			canEditSettings={projectIsAdmin(project)}
			serverId={serverId}
			onSearchChange={setSearch}
		/>
	)
}

function ServerNotFound() {
	const { orgSlug, projectSlug } = Route.useParams()
	return (
		<EntityNotFound
			title="Server not found"
			back={
				<Link
					to="/$orgSlug/$projectSlug/servers"
					params={{ orgSlug, projectSlug }}
				/>
			}
			label="Back to servers"
		/>
	)
}
