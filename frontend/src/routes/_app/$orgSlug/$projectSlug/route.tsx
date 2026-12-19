import { createFileRoute, notFound } from "@tanstack/react-router"
import { ProjectNotFound } from "@/components/project-not-found"
import { setServerLabels } from "@/components/games/minecraft"
import { findBySlug } from "@/lib/project-lookup"
import { projectPackQuery } from "@/lib/queries/packs"
import { dashboardsQuery } from "@/lib/queries/dashboards"
import { projectsQuery } from "@/lib/queries/orgs"
import { eventNamesQuery } from "@/lib/queries/events"
import { minecraftServersQuery } from "@/lib/queries/servers"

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
	loader: async ({ context }) => {
		await context.queryClient.ensureQueryData(
			projectPackQuery(context.project.id)
		)
		const dashboards = context.queryClient.ensureQueryData(
			dashboardsQuery(context.project.id)
		)
		if (context.project.type === "minecraft") {
			const [activeServers, archivedServers] = await Promise.all([
				context.queryClient.ensureQueryData(
					minecraftServersQuery(context.project.id, false)
				),
				context.queryClient.ensureQueryData(
					minecraftServersQuery(context.project.id, true)
				),
			])
			if (activeServers.length === 0 && archivedServers.length === 0) {
				await context.queryClient.prefetchQuery(
					eventNamesQuery(context.project.id)
				)
			}
			setServerLabels([...activeServers, ...archivedServers])
		}
		return dashboards
	},
	notFoundComponent: ProjectNotFound,
})
