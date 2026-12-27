import type { QueryClient } from "@tanstack/react-query"
import { projectsQuery } from "@/lib/queries/workspace/orgs"

/**
 * Where to send the user after landing on an org: its first project, in the same order the
 * project list shows, so a project is selected whenever the org has one.
 */
export async function orgLandingTarget(
	queryClient: QueryClient,
	org: { id: string; slug: string }
) {
	const projects = await queryClient.ensureQueryData(projectsQuery(org.id))
	const firstProject = projects.at(0)
	if (firstProject) {
		return {
			to: "/$orgSlug/$projectSlug",
			params: { orgSlug: org.slug, projectSlug: firstProject.slug },
		} as const
	}
	return { to: "/$orgSlug", params: { orgSlug: org.slug } } as const
}
