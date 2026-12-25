import {
	Link,
	createFileRoute,
	notFound,
	useNavigate,
} from "@tanstack/react-router"
import { EntityNotFound } from "@/components/empty-state"
import { NotFoundPage } from "@/components/error-page"
import { minecraftServersQuery } from "@/lib/queries/servers"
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
import { prefetchPageData } from "@/lib/queries/prefetch"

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
		const [active, archived] = await Promise.all([
			context.queryClient.ensureQueryData(
				minecraftServersQuery(context.project.id, false)
			),
			context.queryClient.ensureQueryData(
				minecraftServersQuery(context.project.id, true)
			),
		])
		const server = [...active, ...archived].find(
			(candidate) => candidate.id === params.serverId
		)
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
