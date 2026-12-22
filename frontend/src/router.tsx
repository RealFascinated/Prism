import { QueryClient } from "@tanstack/react-query"
import { createRouter as createTanStackRouter } from "@tanstack/react-router"
import { setupRouterSsrQueryIntegration } from "@tanstack/react-router-ssr-query"
import { ErrorPage, NotFoundPage } from "./components/error-page"
import { routeTree } from "./routeTree.gen"

/** Data fetched on the server is dehydrated into the page and counts as fresh for this long, so the first client render does not refetch it. */
const freshForMs = 30_000

export function getRouter() {
	const queryClient = new QueryClient({
		defaultOptions: { queries: { retry: false, staleTime: freshForMs } },
	})

	const router = createTanStackRouter({
		routeTree,
		context: { queryClient },
		scrollRestoration: true,
		defaultPreload: "intent",
		defaultPreloadStaleTime: 0,
		defaultErrorComponent: ErrorPage,
		notFoundMode: "root",
		defaultNotFoundComponent: NotFoundPage,
	})

	setupRouterSsrQueryIntegration({ router, queryClient })

	return router
}

declare module "@tanstack/react-router" {
	interface Register {
		router: ReturnType<typeof getRouter>
	}
	interface StaticDataRouteOption {
		fullWidth?: boolean
	}
}
