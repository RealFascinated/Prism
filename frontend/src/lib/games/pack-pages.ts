import type { QueryClient } from "@tanstack/react-query"
import { notFound } from "@tanstack/react-router"
import type { LucideIcon } from "lucide-react"
import type { FileRoutesByTo } from "@/routeTree.gen"
import type { GamePageSearch } from "@/lib/queries/games/game-page"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { projectPackQuery } from "@/lib/queries/workspace/packs"

/** What every curated page component receives from its route. */
export type PackPageProps = {
	projectId: string
	/** Epoch milliseconds the page resolved its range at, so server and client render the same range. */
	now: number
	search: GamePageSearch
	onSearchChange: (patch: Partial<GamePageSearch>) => void
	/** The user administers the project, so may change its settings (archive and restore servers). */
	canEditSettings: boolean
}

/** A dedicated project route a curated page is served from, such as the servers page. */
type PackPageRoute = keyof FileRoutesByTo

/** A page a game folder registers for one project type. */
export type PackPage = {
	id: string
	label: string
	icon: LucideIcon
	/** The route that renders the page; the sidebar links to it. */
	to: PackPageRoute
}

/** Registered pages by project type, then page ID: a page ID only means something within its type. */
const pagesByType = new Map<string, Map<string, PackPage>>()

/**
 * Registers a game folder's pages for a project type. Called from the game's `index.ts`, so
 * this file names no game and no page.
 *
 * @param projectType the pack type the pages belong to, such as the game's slug
 */
export function registerPackPages(
	projectType: string,
	pages: readonly PackPage[]
): void {
	pagesByType.set(projectType, new Map(pages.map((page) => [page.id, page])))
}

/** The registered page for a pack's page ID, or undefined when the type registered none. */
export function findPackPage(
	projectType: string,
	pageId: string
): PackPage | undefined {
	return pagesByType.get(projectType)?.get(pageId)
}

/**
 * Resolves a dedicated page route. The page is reachable only when the project's pack lists its
 * ID and a game folder registered it; anything else is not found.
 *
 * @throws notFound when the pack does not list the page or no page is registered for it
 */
export async function guardPackPage(
	queryClient: QueryClient,
	projectId: string,
	pageId: string
): Promise<PackPage> {
	const pack = await queryClient.ensureQueryData(projectPackQuery(projectId))
	if (!pack.pages.includes(pageId)) {
		throw notFound()
	}
	const page = findPackPage(pack.type, pageId)
	if (!page) {
		throw notFound()
	}
	return page
}

/**
 * The loader of a dedicated page route: guards the page, then warms its data at the instant the
 * component renders with.
 *
 * @param prefetch warms the page's queries for the range resolved at `now`
 * @throws notFound as `guardPackPage` does
 */
export async function loadPackPage(
	queryClient: QueryClient,
	projectId: string,
	pageId: string,
	prefetch: (now: number) => Promise<unknown>
): Promise<{ now: number; packPage: string }> {
	const now = Date.now()
	const page = await guardPackPage(queryClient, projectId, pageId)
	await prefetchPageData([prefetch(now)])
	return { now, packPage: page.label }
}
