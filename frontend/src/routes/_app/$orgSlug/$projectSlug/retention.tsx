import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { RetentionPage } from "@/components/games/minecraft/retention-page"
import { MinecraftOnboardingGate } from "@/components/games/minecraft/onboarding-card"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import { prefetchRetentionPage } from "@/lib/queries/minecraft-prefetch"
import { prefetchPageData } from "@/lib/queries/prefetch"
import {
	type RetentionSearch,
	retentionSearchSchema,
} from "@/lib/queries/retention"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/retention")({
	validateSearch: retentionSearchSchema,
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Retention") }] }),
	loaderDeps: ({ search }) => search,
	loader: async ({ context, deps }) => {
		const now = Date.now()
		const packPage = await guardPackPage(
			context.queryClient,
			context.project.id,
			"retention"
		)
		await prefetchPageData([
			prefetchRetentionPage(context.queryClient, context.project.id, deps, now),
		])
		return { now, packPage: packPage.label }
	},
	component: RetentionRoute,
})

function RetentionRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
		<MinecraftOnboardingGate projectId={project.id}>
			<RetentionPage
				projectId={project.id}
				now={now}
				search={search}
				onSearchChange={(patch: Partial<RetentionSearch>) =>
					void navigate({
						search: (previous) => ({ ...previous, ...patch }),
						replace: true,
					})
				}
			/>
		</MinecraftOnboardingGate>
	)
}
