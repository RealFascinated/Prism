import { Outlet, createFileRoute, notFound } from "@tanstack/react-router"
import { EmptyState } from "@/components/empty-state"
import { findBySlug } from "@/lib/project-lookup"
import { dashboardsQuery } from "@/lib/queries/dashboards"
import { projectsQuery } from "@/lib/queries/orgs"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug")({
	beforeLoad: async ({ context, params }) => {
		const projects = await context.queryClient.ensureQueryData(
			projectsQuery(context.org.id)
		)
		const project = findBySlug(projects, params.projectSlug)
		if (!project) {
			throw notFound()
		}
		return { project }
	},
	loader: ({ context }) =>
		context.queryClient.ensureQueryData(dashboardsQuery(context.project.id)),
	notFoundComponent: () => (
		<EmptyState
			title="Project not found"
			description="It may not exist, or you may not have access."
		/>
	),
	component: Outlet,
})
