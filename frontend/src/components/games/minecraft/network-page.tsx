import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { useEffect } from "react"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
import { PageHeader } from "@/components/page-header"
import { Card, CardContent } from "@/components/ui/card"
import type { PackPageProps } from "@/lib/pack-pages"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import {
	isSnapshotMoved,
	networkSeriesOptions,
	pinOf,
	presenceQuery,
	presenceQueryKey,
} from "@/lib/queries/network"
import { minecraftServersQuery } from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import { GameQueryState } from "@/components/game-query-state"
import { allServers, serverOptionsOf } from "./players-page"
import { NetworkRankings } from "./network-rankings"
import { NetworkServers } from "./network-servers"
import { OnlineChartCard } from "./online-histogram"
import {
	presenceStateProps,
	NewPlayersCard,
	OnlineNowCard,
	PlayersTotalCard,
} from "./network-stats"

/**
 * The Network page: the project's landing page for Minecraft. It shows the network's players and
 * online counts, then the acquisition and per-server breakdowns. The first answer, the online
 * series, pins the instant and the snapshot, and every other card reads that same pin, so the
 * page never mixes two instants. A moved snapshot re-reads the pin and the cards follow it.
 *
 * @param props the project, the page range and URL state from the route
 */
export function NetworkPage({
	projectId,
	now,
	search,
	onSearchChange,
}: PackPageProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const serverId = search.server
	const refetchInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const servers = [
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	]

	const seriesOptions = networkSeriesOptions(serverId, range)
	const seriesQuery = useQuery({
		...presenceQuery(projectId, seriesOptions),
		refetchInterval,
	})
	const pin =
		seriesQuery.data === undefined ? undefined : pinOf(seriesQuery.data)

	const pinKeyText = JSON.stringify(presenceQueryKey(projectId, seriesOptions))
	useEffect(
		() =>
			queryClient.getQueryCache().subscribe((event) => {
				if (
					event.type === "updated" &&
					isSnapshotMoved(event.query.state.error)
				) {
					void queryClient.invalidateQueries({
						predicate: (query) => JSON.stringify(query.queryKey) === pinKeyText,
					})
				}
			}),
		[queryClient, pinKeyText]
	)

	const gameAnalyticsKey = ["projects", projectId, "game-analytics"] as const
	const loading = useIsFetching({ queryKey: gameAnalyticsKey }) > 0
	const compareChange = (next: boolean) => onSearchChange({ compare: next })
	return (
		<div className="flex flex-col gap-4">
			<PageHeader title="Network">
				<OptionSelect
					id="network-server"
					aria-label="Server"
					value={serverId ?? allServers}
					options={serverOptionsOf(servers)}
					onValueChange={(next) =>
						onSearchChange({ server: next === allServers ? undefined : next })
					}
				/>
			</PageHeader>
			<GamePageToolbar
				search={search}
				now={now}
				loading={loading}
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: gameAnalyticsKey })
				}
				onSearchChange={onSearchChange}
			/>
			{pin === undefined ? (
				<Card>
					<CardContent>
						<GameQueryState
							{...presenceStateProps(seriesQuery, seriesQuery.data, false)}
						>
							<span />
						</GameQueryState>
					</CardContent>
				</Card>
			) : (
				<>
					<div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
						<PlayersTotalCard
							projectId={projectId}
							serverId={serverId}
							pin={pin}
							now={now}
							refetchInterval={refetchInterval}
							locale={locale}
						/>
						<NewPlayersCard
							projectId={projectId}
							serverId={serverId}
							pin={pin}
							now={now}
							refetchInterval={refetchInterval}
							locale={locale}
						/>
						<OnlineNowCard
							projectId={projectId}
							serverId={serverId}
							pin={pin}
							now={now}
							refetchInterval={refetchInterval}
							locale={locale}
							answer={seriesQuery.data}
							query={seriesQuery}
						/>
					</div>
					<OnlineChartCard
						projectId={projectId}
						serverId={serverId}
						pin={pin}
						answer={seriesQuery.data}
						query={seriesQuery}
						range={range}
						previousRange={previousRange}
						compare={compare}
						onCompareChange={compareChange}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
					<NetworkRankings
						projectId={projectId}
						serverId={serverId}
						pin={pin}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
					<NetworkServers
						projectId={projectId}
						pin={pin}
						range={range}
						serverId={serverId}
						onSelectServer={(selected) => onSearchChange({ server: selected })}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
				</>
			)}
		</div>
	)
}
