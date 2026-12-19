import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { useEffect } from "react"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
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
import type { PackPageProps } from "@/lib/pack-pages"
import { allServers, serverOptionsOf } from "./players-page"
import { NetworkRankings } from "./network-rankings"
import { NetworkServersTable } from "./network-servers"
import { OnlineChartCard, type OnlineChartProps } from "./online-histogram"
import {
	type NetworkSectionProps,
	onlineNowStat,
	peakOnlineStat,
	presenceStateProps,
	useNewPlayersStat,
	usePlayersTotalStat,
	useReturningPlayersStat,
	useSessionActivityStats,
} from "./network-stats"
import {
	ChartPanel,
	ListPanel,
	PageColumn,
	SectionHeading,
	type StatItem,
} from "./page-kit"

/**
 * The Network page: the project's landing page for Minecraft. It shows the network's players
 * online, a compact activity summary, the servers table and where players come from. Per-server
 * detail lives on the Servers page. The first answer, the online series, pins the instant and the
 * snapshot, and every other card reads that same pin, so the page never mixes two instants. A
 * moved snapshot re-reads the pin and the cards follow it.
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
	const listPending = activeServers.isPending || archivedServers.isPending
	const listError = activeServers.error ?? archivedServers.error
	const onRetryList = () => {
		void activeServers.refetch()
		void archivedServers.refetch()
	}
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
					<div className="grid min-w-0 items-stretch gap-4 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
						<NetworkLead
							section={{
								projectId,
								serverId,
								range,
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
						<NetworkActivitySummary
							section={{
								projectId,
								serverId,
								range,
								pin,
								now,
								refetchInterval,
								locale,
							}}
						/>
					</div>
					<NetworkServersTable
						projectId={projectId}
						servers={servers}
						serverId={serverId}
						range={range}
						pin={pin}
						now={now}
						refetchInterval={refetchInterval}
						locale={locale}
						listPending={listPending}
						listError={listError}
						onRetryList={onRetryList}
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
 * The wide lead panel: online count and peak over the Players online chart.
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
	const figures = [
		onlineNowStat(section, chart.answer, chart.query),
		peakOnlineStat(chart.answer, chart.query, section.locale),
	]
	return <OnlineChartCard {...chart} figures={figures} />
}

/**
 * The narrow activity summary beside the Players online chart: unique, new and returning players,
 * plus the scoped session figures. Every figure reads the page's pinned snapshot.
 *
 * @param props.section the pin and filters every figure shares
 */
function NetworkActivitySummary({ section }: { section: NetworkSectionProps }) {
	const total = usePlayersTotalStat(section)
	const newPlayers = useNewPlayersStat(section)
	const returning = useReturningPlayersStat(section)
	const sessions = useSessionActivityStats(section)
	const items: StatItem[] = [total, newPlayers, returning, ...sessions]
	return (
		<ListPanel title="Player activity" className="h-full">
			<div className="flex flex-1 flex-col divide-y">
				{items.map((item) => (
					<div
						key={item.label}
						className="flex flex-1 items-center justify-between gap-3 py-2.5"
					>
						<span className="text-sm text-muted-foreground">{item.label}</span>
						{item.pending ? (
							<span aria-busy="true" className="h-5" />
						) : (
							<span className="flex min-w-0 flex-col items-end text-right">
								<span
									className={
										item.warn
											? "text-sm font-medium text-destructive tabular-nums"
											: "text-sm font-medium tabular-nums"
									}
								>
									{item.value}
								</span>
								{item.detail !== undefined && (
									<span className="text-xs text-muted-foreground">
										{item.detail}
									</span>
								)}
							</span>
						)}
					</div>
				))}
			</div>
		</ListPanel>
	)
}
