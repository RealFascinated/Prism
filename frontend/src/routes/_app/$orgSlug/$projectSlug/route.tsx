import type { QueryClient } from "@tanstack/react-query"
import { createFileRoute, notFound } from "@tanstack/react-router"
import { ProjectNotFound } from "@/components/project-not-found"
import { setServerLabels } from "@/components/games/minecraft"
import { findBySlug } from "@/lib/project-lookup"
import { projectPackQuery, projectTypesQuery } from "@/lib/queries/packs"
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
		// `beforeLoad` found the project among those the caller may open, so nothing here has to wait
		// for another request to prove access.
		const [dashboards] = await Promise.all([
			context.queryClient.ensureQueryData(dashboardsQuery(context.project.id)),
			context.queryClient.ensureQueryData(projectPackQuery(context.project.id)),
			context.queryClient.ensureQueryData(projectTypesQuery),
			context.project.type === "minecraft"
				? loadMinecraftServers(context.queryClient, context.project.id)
				: undefined,
		])
		return dashboards
	},
	notFoundComponent: ProjectNotFound,
})

/**
 * Loads a Minecraft project's servers and sets their labels. A project with no servers
 * also prefetches its event names, since those are what its first screen shows.
 */
async function loadMinecraftServers(
	queryClient: QueryClient,
	projectId: string
): Promise<void> {
	const [activeServers, archivedServers] = await Promise.all([
		queryClient.ensureQueryData(minecraftServersQuery(projectId, false)),
		queryClient.ensureQueryData(minecraftServersQuery(projectId, true)),
	])
	if (activeServers.length === 0 && archivedServers.length === 0) {
		await queryClient.prefetchQuery(eventNamesQuery(projectId))
	}
	setServerLabels([...activeServers, ...archivedServers])
}
