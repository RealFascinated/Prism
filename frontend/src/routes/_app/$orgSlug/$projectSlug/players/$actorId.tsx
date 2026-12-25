import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { ActorProfilePage } from "@/components/games/minecraft/actor-profile"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/onboarding-card"
import { actorProfileQuery } from "@/lib/queries/actor-profile"
import { pageTitle } from "@/lib/page-title"
import { playerKind } from "@/lib/queries/players"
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
	loaderDeps: ({ search }) => search,
	loader: async ({ context, params, deps }) => {
		const now = Date.now()
		await guardPackPage(context.queryClient, context.project.id, "players")
		const profileOptions = actorProfileQuery(
			context.project.id,
			playerKind,
			params.actorId
		)
		const [profile] = await Promise.all([
			context.queryClient
				.ensureQueryData(profileOptions)
				.catch(() => undefined),
			prefetchActorProfilePage(
				context.queryClient,
				context.project.id,
				params.actorId,
				resolveGameRange(deps, now)
			),
		])
		const playerName = profile?.traits.player_name
		return {
			now,
			name:
				typeof playerName === "string" && playerName ? playerName : undefined,
		}
	},
	component: ActorProfileRoute,
	head: ({ loaderData }) => ({
		meta: [{ title: pageTitle(loaderData?.name ?? "Player profile") }],
	}),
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
