import { useQuery, useSuspenseQuery } from "@tanstack/react-query"
import { findBySlug } from "@/lib/project/project-lookup"
import { orgsQuery, projectsQuery } from "@/lib/queries/workspace/orgs"

/**
 * Looks up the org and project from the URL slugs. The route loaders have already
 * put the orgs and projects in the cache, so both are present on the first render.
 */
export function useProject(orgSlug: string, projectSlug: string) {
	const { data: orgs } = useSuspenseQuery(orgsQuery)
	const org = findBySlug(orgs, orgSlug)
	const { data: projects } = useQuery({
		...projectsQuery(org?.id ?? ""),
		enabled: org !== undefined,
	})
	return {
		org,
		orgs,
		projects,
		project: projects && findBySlug(projects, projectSlug),
	}
}
