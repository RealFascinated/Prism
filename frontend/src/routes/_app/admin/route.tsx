import { createFileRoute, notFound } from "@tanstack/react-router"
import { EmptyState } from "@/components/shared/empty-state"
import { isInstanceAdmin } from "@/lib/project/entities"

export const Route = createFileRoute("/_app/admin")({
	beforeLoad: ({ context }) => {
		if (!isInstanceAdmin(context.user)) {
			throw notFound()
		}
	},
	notFoundComponent: () => (
		<EmptyState
			title="Page not found"
			description="It may not exist, or you may not have access."
		/>
	),
})
