import { Link, createFileRoute, notFound } from "@tanstack/react-router"
import { EntityNotFound } from "@/components/shared/empty-state"
import { findBySlug } from "@/lib/project/project-lookup"
import { dashboardsQuery } from "@/lib/queries/dashboard/dashboards"
import { orgsQuery, projectsQuery } from "@/lib/queries/workspace/orgs"
import { readRememberedProject } from "@/lib/project/selected-project"

export const Route = createFileRoute("/_app/$orgSlug")({
	beforeLoad: async ({ context, params }) => {
		const orgs = await context.queryClient.ensureQueryData(orgsQuery)
		const org = findBySlug(orgs, params.orgSlug)
		if (!org) {
			throw notFound()
		}
		await context.queryClient.ensureQueryData(projectsQuery(org.id))
		return { org }
	},
	loader: async ({ context, params }) => {
		const projects = await context.queryClient.ensureQueryData(
			projectsQuery(context.org.id)
		)
		const rememberedSlug = readRememberedProject(params.orgSlug)
		const project = rememberedSlug && findBySlug(projects, rememberedSlug)
		if (project) {
			await context.queryClient.ensureQueryData(dashboardsQuery(project.id))
		}
	},
	notFoundComponent: () => (
		<EntityNotFound
			title="Organisation not found"
			description="It may not exist, or you may not be a member."
			back={<Link to="/" />}
			label="Go to home"
		/>
	),
})
