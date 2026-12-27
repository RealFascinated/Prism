import {
	Outlet,
	createFileRoute,
	redirect,
	useMatches,
} from "@tanstack/react-router"
import { AppHeader } from "@/components/shell/app-header"
import { AppSidebar } from "@/components/shell/app-sidebar"
import { SidebarInset, SidebarProvider } from "@/components/ui/sidebar"
import { isInstanceAdmin } from "@/lib/project/entities"
import {
	currentUserQuery,
	setupStatusQuery,
} from "@/lib/queries/workspace/auth"
import { orgsQuery } from "@/lib/queries/workspace/orgs"

export const Route = createFileRoute("/_app")({
	beforeLoad: async ({ context, location }) => {
		if (import.meta.env.SSR) {
			// Server-only: in the browser a 401 from orgs makes the API client send the visitor to login at the current path, which would skip this redirect.
			void context.queryClient.prefetchQuery(orgsQuery)
		}
		const user = await context.queryClient.fetchQuery(currentUserQuery)
		if (!user) {
			const setupRequired =
				await context.queryClient.fetchQuery(setupStatusQuery)
			throw redirect(
				setupRequired
					? { to: "/setup" }
					: { to: "/login", search: { redirect: location.href } }
			)
		}
		await context.queryClient.ensureQueryData(orgsQuery)
		return { user }
	},
	component: AppShell,
})

function AppShell() {
	const { user } = Route.useRouteContext()
	const fullWidth = useMatches({
		select: (matches) => matches.some((match) => match.staticData.fullWidth),
	})

	return (
		<SidebarProvider>
			<AppSidebar
				displayName={user.displayName}
				email={user.email}
				isInstanceAdmin={isInstanceAdmin(user)}
			/>
			<SidebarInset className="h-svh min-h-0 min-w-0 overflow-hidden">
				<AppHeader />
				<div className="min-h-0 flex-1 overflow-y-auto p-3 md:p-4">
					{fullWidth ? (
						<Outlet />
					) : (
						<div className="w-full max-w-6xl">
							<Outlet />
						</div>
					)}
				</div>
			</SidebarInset>
		</SidebarProvider>
	)
}
