import { useIsFetching, useQueryClient } from "@tanstack/react-query"
import type { ReactNode } from "react"
import { CompareToggle } from "@/components/shared/compare-toggle"
import { PageTitle } from "@/components/shell/page-header"
import { PageToolbar } from "@/components/shell/page-toolbar"
import { RefreshControl } from "@/components/dashboard/refresh-control"
import { TimeRangePicker } from "@/components/shared/time-range-picker"
import { refreshChoicesFor } from "@/lib/dashboard/dashboards"
import { queryKeys } from "@/lib/queries/keys"
import {
	defaultGameRefresh,
	type GamePageSearch,
	resolveGameRange,
} from "@/lib/queries/games/game-page"

type GamePageToolbarProps = {
	title: string
	/** An optional badge or link shown beside the page title, such as a server's software. */
	titleAccessory?: ReactNode
	/** Page filters, such as the server select, shown before the time control. */
	filters?: ReactNode
	search: GamePageSearch
	/** Epoch milliseconds the page resolved its range at. */
	now: number
	/** Some of the page's queries are loading, so the refresh icon spins. */
	loading: boolean
	onRefresh: () => void
	onSearchChange: (patch: Partial<GamePageSearch>) => void
	/** Shows the Compare to previous period switch, for pages whose charts overlay it. */
	comparable?: boolean
}

/**
 * The header of a curated page: its title on the left and, on the right, its filters, the compare
 * switch and the one time control with refresh. It sticks under the app header, and every choice is
 * written to the URL.
 */
export function GamePageToolbar({
	title,
	titleAccessory,
	filters,
	search,
	now,
	loading,
	onRefresh,
	onSearchChange,
	comparable = false,
}: GamePageToolbarProps) {
	const refresh = search.refresh ?? defaultGameRefresh
	return (
		<PageToolbar
			start={
				<div className="flex min-w-0 items-center gap-2 max-md:flex-wrap">
					<PageTitle>{title}</PageTitle>
					{titleAccessory}
				</div>
			}
		>
			{filters}
			{comparable && (
				<CompareToggle
					compare={search.compare === true}
					onChange={(next) => onSearchChange({ compare: next })}
				/>
			)}
			<TimeRangePicker
				range={resolveGameRange(search, now)}
				onChange={(next) => onSearchChange(next)}
			/>
			<RefreshControl
				interval={refresh}
				choices={refreshChoicesFor(refresh)}
				loading={loading}
				onRefresh={onRefresh}
				onIntervalChange={(next) => onSearchChange({ refresh: next })}
			/>
		</PageToolbar>
	)
}

/**
 * The refresh wiring of a game page: whether any game-analytics query is loading, and a refresh that
 * reloads all of them.
 *
 * @param projectId the project the page shows
 */
export function useGameAnalyticsRefresh(projectId: string) {
	const queryClient = useQueryClient()
	const queryKey = queryKeys.gameAnalyticsAll(projectId)
	const loading = useIsFetching({ queryKey }) > 0
	const refresh = () => void queryClient.invalidateQueries({ queryKey })
	return { loading, refresh }
}
