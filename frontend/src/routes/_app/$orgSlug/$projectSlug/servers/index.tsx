import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { ServersPage } from "@/components/games/minecraft/servers-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/onboarding-card"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import {
	type GamePageSearch,
	gamePageSearchSchema,
} from "@/lib/queries/game-page"
import { projectIsAdmin } from "@/lib/entities"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/servers/")({
	validateSearch: gamePageSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Servers") }] }),
	loader: async ({ context }) => {
		const packPage = await guardPackPage(
			context.queryClient,
			context.project.id,
			"servers"
		)
		return { now: Date.now(), packPage: packPage.label }
	},
	component: ServersRoute,
})

function ServersRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { orgSlug, projectSlug } = Route.useParams()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<ServersPage
				projectId={project.id}
				now={now}
				search={search}
				canEditSettings={projectIsAdmin(project)}
				onOpenServer={(serverId: string) =>
					void navigate({
						to: "/$orgSlug/$projectSlug/servers/$serverId",
						params: { orgSlug, projectSlug, serverId },
					})
				}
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
