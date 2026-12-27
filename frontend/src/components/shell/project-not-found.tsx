import { Link, useParams } from "@tanstack/react-router"
import { EntityNotFound } from "@/components/shared/empty-state"

export function ProjectNotFound() {
	const { orgSlug } = useParams({ from: "/_app/$orgSlug" })
	return (
		<EntityNotFound
			title="Project not found"
			description="It may not exist, or you may not have access."
			back={<Link to="/$orgSlug" params={{ orgSlug }} />}
			label="Back to projects"
		/>
	)
}
