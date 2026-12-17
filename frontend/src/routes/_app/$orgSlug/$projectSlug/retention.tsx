import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { RetentionPage } from "@/components/games/minecraft/retention-page"
import { pageTitle } from "@/lib/page-title"
import { guardPackPage } from "@/lib/pack-pages"
import {
	type RetentionSearch,
	retentionSearchSchema,
} from "@/lib/queries/retention"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/retention")({
	validateSearch: retentionSearchSchema,
	head: () => ({ meta: [{ title: pageTitle("Retention") }] }),
	loader: async ({ context }) => {
		await guardPackPage(context.queryClient, context.project.id, "retention")
		return { now: Date.now() }
	},
	component: RetentionRoute,
})

function RetentionRoute() {
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const { project } = Route.useRouteContext()
	const navigate = useNavigate({ from: Route.fullPath })
	return (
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
	)
}
