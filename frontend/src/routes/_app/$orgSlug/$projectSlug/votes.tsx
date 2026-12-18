import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { VotesPage } from "@/components/games/minecraft/votes-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/onboarding-card"
import { projectIsAdmin } from "@/lib/entities"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import { type VotesSearch, votesSearchSchema } from "@/lib/queries/votes"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/votes")({
	validateSearch: votesSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Votes") }] }),
	loader: async ({ context }) => {
		const packPage = await guardPackPage(
			context.queryClient,
			context.project.id,
			"votes"
		)
		return { now: Date.now(), packPage: packPage.label }
	},
	component: VotesRoute,
})

function VotesRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<VotesPage
				projectId={project.id}
				now={now}
				search={search}
				canEditSettings={projectIsAdmin(project) && !project.archivedAt}
				onSearchChange={(patch: Partial<VotesSearch>) =>
					void navigate({
						search: (previous) => ({ ...previous, ...patch }),
						replace: true,
					})
				}
			/>
		</MinecraftOnboardingGate>
	)
}
