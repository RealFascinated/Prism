import { defaultShouldDehydrateQuery, QueryClient } from "@tanstack/react-query"
import { createRouter as createTanStackRouter } from "@tanstack/react-router"
import { setupRouterSsrQueryIntegration } from "@tanstack/react-router-ssr-query"
import { ErrorPage, NotFoundPage } from "@/components/shell/error-page"
import { routeTree } from "./routeTree.gen"

/** Data fetched on the server is dehydrated into the page and counts as fresh for this long, so the first client render does not refetch it. */
const freshForMs = 30_000

/**
 * Creates the app router with its own query client. Only successful queries reach the browser: the server
 * renders a failed query as loading, so a dehydrated error would not match that markup on hydration.
 *
 * @returns a new router, one per server request
 */
export function getRouter() {
	const queryClient = new QueryClient({
		defaultOptions: {
			queries: { retry: false, staleTime: freshForMs },
			dehydrate: { shouldDehydrateQuery: defaultShouldDehydrateQuery },
		},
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
