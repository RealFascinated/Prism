import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { useEffect } from "react"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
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
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import { GameQueryState } from "@/components/game-query-state"
import { allServers, serverOptionsOf } from "./players-page"
import { NetworkRankings } from "./network-rankings"
import { OnlineChartCard, type OnlineChartProps } from "./online-histogram"
import {
	type NetworkSectionProps,
	onlineNowStat,
	peakOnlineStat,
	presenceStateProps,
	useNewPlayersStat,
	usePlayersTotalStat,
} from "./network-stats"
import {
	ChartPanel,
	PageColumn,
	SectionHeading,
	type StatItem,
} from "./page-kit"

/**
 * The Network page: the project's landing page for Minecraft. It shows the network's players and
 * online counts, then where players come from. Per-server detail lives on the Servers page. The first answer, the online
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
	return (
		<PageColumn>
			<GamePageToolbar
				title="Network"
				filters={
					<OptionSelect
						id="network-server"
						aria-label="Server"
						value={serverId ?? allServers}
						options={serverOptionsOf(servers)}
						onValueChange={(next) =>
							onSearchChange({ server: next === allServers ? undefined : next })
						}
					/>
				}
				comparable
				search={search}
				now={now}
				loading={loading}
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: gameAnalyticsKey })
				}
				onSearchChange={onSearchChange}
			/>
			{pin === undefined ? (
				<ChartPanel size="main">
					<GameQueryState
						{...presenceStateProps(seriesQuery, seriesQuery.data, false)}
						layout="chart"
					>
						<span />
					</GameQueryState>
				</ChartPanel>
			) : (
				<>
					<NetworkLead
						section={{
							projectId,
							serverId,
							pin,
							now,
							refetchInterval,
							locale,
						}}
						chart={{
							projectId,
							serverId,
							pin,
							answer: seriesQuery.data,
							query: seriesQuery,
							range,
							previousRange,
							compare,
							refetchInterval,
							locale,
						}}
					/>
					<SectionHeading title="Where players come from" />
					<NetworkRankings
						projectId={projectId}
						serverId={serverId}
						pin={pin}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
				</>
			)}
		</PageColumn>
	)
}

/**
 * The lead panel: the headline figures over the Players online chart.
 *
 * @param props.section the pin and filters every figure shares
 * @param props.chart the chart's props
 */
function NetworkLead({
	section,
	chart,
}: {
	section: NetworkSectionProps
	chart: Omit<OnlineChartProps, "figures">
}) {
	const figures = useNetworkFigures(section, chart.answer, chart.query)
	return <OnlineChartCard {...chart} figures={figures} />
}

/**
 * The page's headline figures, all read at the page's pin.
 *
 * @param section the pin and filters every figure shares
 * @param answer the page's presence series, which holds the current and peak counts
 * @param query the state of that series
 */
function useNetworkFigures(
	section: NetworkSectionProps,
	answer: GameAnalyticsResponse | undefined,
	query: { isPending: boolean; error: unknown; refetch: () => unknown }
): StatItem[] {
	const total = usePlayersTotalStat(section)
	const newPlayers = useNewPlayersStat(section)
	return [
		onlineNowStat(section, answer, query),
		peakOnlineStat(answer, query, section.locale),
		total,
		newPlayers,
	]
}
