import type { ReactNode } from "react"
import { EmptyState } from "@/components/empty-state"
import type { Org, Project } from "@/lib/entities"
import { useProject } from "@/lib/use-project"

type ProjectGateProps = {
	orgSlug: string
	projectSlug: string
	children: (loaded: { org: Org; project: Project }) => ReactNode
}

/** Resolves the org and project from the URL; the route loaders have already put them in the cache. */
export function ProjectGate({
	orgSlug,
	projectSlug,
	children,
}: ProjectGateProps) {
	const { org, project } = useProject(orgSlug, projectSlug)

	if (!org || !project) {
		return (
			<EmptyState
				title="Project not found"
				description="It may not exist, or you may not have access."
			/>
		)
	}
	return children({ org, project })
}
