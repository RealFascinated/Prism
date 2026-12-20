import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { ActorProfilePage } from "@/components/games/minecraft/actor-profile"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/onboarding-card"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import {
	type GamePageSearch,
	gamePageSearchSchema,
	resolveGameRange,
} from "@/lib/queries/game-page"
import { prefetchActorProfilePage } from "@/lib/queries/minecraft-prefetch"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/players/$actorId"
)({
	validateSearch: gamePageSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Player profile") }] }),
	loaderDeps: ({ search }) => search,
	loader: async ({ context, params, deps }) => {
		const now = Date.now()
		const packPage = await guardPackPage(
			context.queryClient,
			context.project.id,
			"players"
		)
		await prefetchActorProfilePage(
			context.queryClient,
			context.project.id,
			params.actorId,
			resolveGameRange(deps, now)
		)
		return { now, packPage: packPage.label }
	},
	component: ActorProfileRoute,
})

function ActorProfileRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { actorId } = Route.useParams()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<ActorProfilePage
				projectId={project.id}
				now={now}
				search={search}
				actorId={actorId}
				onSearchChange={(patch: Partial<GamePageSearch>) =>
					void navigate({
						search: (previous) => ({ ...previous, ...patch }),
						replace: true,
					})
				}
			/>
		</MinecraftOnboardingGate>
	)
}
