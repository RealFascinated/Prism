import { Outlet, createFileRoute, notFound } from "@tanstack/react-router"
import { EmptyState } from "@/components/empty-state"
import { isInstanceAdmin } from "@/lib/entities"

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
	component: Outlet,
})
