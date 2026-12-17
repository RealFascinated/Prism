import { useSuspenseQuery } from "@tanstack/react-query"
import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { PageHeader } from "@/components/page-header"
import { ProjectNotFound } from "@/components/project-not-found"
import { findPackPage, guardPackPage } from "@/lib/pack-pages"
import {
	type GamePageSearch,
	gamePageSearchSchema,
} from "@/lib/queries/game-page"
import { projectPackQuery } from "@/lib/queries/packs"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/pages/$pageId"
)({
	validateSearch: gamePageSearchSchema,
	loader: async ({ context, params }) => {
		await guardPackPage(context.queryClient, context.project.id, params.pageId)
		return { now: Date.now() }
	},
	component: PackPageRoute,
})

function PackPageRoute() {
	const { pageId } = Route.useParams()
	const { now } = Route.useLoaderData()
	const search = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const { project } = Route.useRouteContext()
	const { data: pack } = useSuspenseQuery(projectPackQuery(project.id))
	const page = findPackPage(pack.type, pageId)

	if (!page) {
		return <ProjectNotFound />
	}
	const PageComponent = page.component
	return (
		<div className="flex flex-col gap-4">
			<PageHeader title={page.label} />
			<PageComponent
				projectId={project.id}
				now={now}
				search={search}
				onSearchChange={(patch: Partial<GamePageSearch>) =>
					void navigate({
						search: (previous) => ({ ...previous, ...patch }),
						replace: true,
					})
				}
			/>
		</div>
	)
}
