import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { ActorProfilePage } from "@/components/games/minecraft/players/actor-profile"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/setup/onboarding-card"
import { actorProfileQuery } from "@/lib/queries/players/actor-profile"
import { pageTitle } from "@/lib/page-title"
import { playerKind } from "@/lib/queries/players/players"
import { guardPackPage } from "@/lib/games/pack-pages"
import {
	gamePageSearchSchema,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import { prefetchActorProfilePage } from "@/lib/queries/games/minecraft-prefetch"
import { replaceSearchPatcher } from "@/lib/replace-search"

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
	const setSearch = replaceSearchPatcher(navigate)
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<ActorProfilePage
				projectId={project.id}
				now={now}
				search={search}
				actorId={actorId}
				onSearchChange={setSearch}
			/>
		</MinecraftOnboardingGate>
	)
}
