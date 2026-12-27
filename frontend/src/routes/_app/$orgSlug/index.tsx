import { pageTitle } from "@/lib/page-title"
import { useSuspenseQuery } from "@tanstack/react-query"
import { Link, createFileRoute } from "@tanstack/react-router"
import { ChevronRightIcon } from "lucide-react"
import { useState } from "react"
import { CreateProjectDialog } from "@/components/shell/create-project-dialog"
import { EmptyState } from "@/components/shared/empty-state"
import { Button } from "@/components/ui/button"
import { PageHeader } from "@/components/shell/page-header"
import { ProjectIcon } from "@/components/project/project-icon"
import { projectsQuery } from "@/lib/queries/workspace/orgs"

export const Route = createFileRoute("/_app/$orgSlug/")({
	component: OrgPage,
	head: ({ match }) => ({
		meta: [
			{
				title: pageTitle(`Projects · ${match.context.org.name}`),
			},
		],
	}),
})

function OrgPage() {
	const { orgSlug } = Route.useParams()
	const { org } = Route.useRouteContext()
	const { data: projects } = useSuspenseQuery(projectsQuery(org.id))
	const [createOpen, setCreateOpen] = useState(false)

	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Projects" description={org.name}>
				{projects.length > 0 && (
					<Button size="sm" onClick={() => setCreateOpen(true)}>
						Create project
					</Button>
				)}
			</PageHeader>
			{projects.length === 0 && (
				<EmptyState
					title="No projects yet"
					description="Create a project to start collecting events."
				>
					<Button onClick={() => setCreateOpen(true)}>Create project</Button>
				</EmptyState>
			)}
			{projects.length > 0 && (
				<ul className="divide-y overflow-hidden rounded-lg border bg-card">
					{projects.map((project) => (
						<li key={project.id}>
							<Link
								to="/$orgSlug/$projectSlug"
								params={{ orgSlug, projectSlug: project.slug }}
								className="flex items-center gap-3 px-4 py-2.5 transition-colors hover:bg-muted"
							>
								<ProjectIcon project={project} />
								<span className="flex min-w-0 flex-1 flex-col leading-tight">
									<span className="truncate font-medium">{project.name}</span>
									<span className="truncate text-[11px] text-muted-foreground">
										{project.slug}
									</span>
								</span>
								<ChevronRightIcon className="size-4 text-muted-foreground" />
							</Link>
						</li>
					))}
				</ul>
			)}
			<CreateProjectDialog
				orgId={org.id}
				orgSlug={orgSlug}
				open={createOpen}
				onOpenChange={setCreateOpen}
			/>
		</div>
	)
}
