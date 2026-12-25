import { isServer } from "@tanstack/react-query"

/**
 * Warms page data in a route loader from already-started `prefetchQuery` calls. The
 * server waits for them so the HTML holds the real data; in the browser navigation
 * does not wait, and the page shows its own loading state for a refetch it triggered. A
 * failed warm-up is dropped in the browser because the page requests the same data itself.
 */
export async function prefetchPageData(prefetching: Promise<unknown>[]) {
	const pending = Promise.all(prefetching)
	if (isServer) {
		await pending
	} else {
		pending.catch(() => undefined)
	}
}
