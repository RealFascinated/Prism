import { PageToolbar } from "@/components/page-toolbar"
import { RefreshControl } from "@/components/refresh-control"
import { TimeRangePicker } from "@/components/time-range-picker"
import { refreshChoicesFor } from "@/lib/dashboards"
import { type GamePageSearch, resolveGameRange } from "@/lib/queries/game-page"

type GamePageToolbarProps = {
	search: GamePageSearch
	/** Epoch milliseconds the page resolved its range at. */
	now: number
	/** Some of the page's queries are loading, so the refresh icon spins. */
	loading: boolean
	onRefresh: () => void
	onSearchChange: (patch: Partial<GamePageSearch>) => void
}

/**
 * The one time control of a curated page: the range picker and the refresh control, in the
 * same toolbar the static dashboards use. Changes are written to the URL.
 */
export function GamePageToolbar({
	search,
	now,
	loading,
	onRefresh,
	onSearchChange,
}: GamePageToolbarProps) {
	const refresh = search.refresh ?? "off"
	return (
		<PageToolbar>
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
