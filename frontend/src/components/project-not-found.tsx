import { EmptyState } from "@/components/empty-state"

export function ProjectNotFound() {
	return (
		<EmptyState
			title="Project not found"
			description="It may not exist, or you may not have access."
		/>
	)
}
