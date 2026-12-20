import { isProxySoftware } from "@/lib/queries/server-analytics"
import { ProxyOnlineChart } from "./proxy-online-chart"
import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { Clock3, Users, type LucideIcon } from "lucide-react"
import { useEffect } from "react"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
import { Skeleton } from "@/components/ui/skeleton"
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
	thirtyDayPeakOptions,
} from "@/lib/queries/network"
import { minecraftServersQuery } from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import type { PackPageProps } from "@/lib/pack-pages"
import { DomainsOverview } from "./domains-overview"
import { ServerSelect, serverOptionsOf } from "./server-select"
import { NetworkRankings } from "./network-rankings"
import { NetworkServersTable } from "./network-servers"
import { OnlineChartCard, type OnlineChartProps } from "./online-histogram"
import { VoteOverviewCard } from "./vote-overview"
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

	const proxy = servers.find(
		(server) => server.id === serverId && isProxySoftware(server.software)
	)
	const seriesOptions = networkSeriesOptions(serverId, range)
	const seriesQuery = useQuery({
		...presenceQuery(projectId, seriesOptions),
		enabled: proxy === undefined,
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
	const serverTable = (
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
	)
	return (
		<PageColumn>
			<GamePageToolbar
				title="Network"
				filters={
					<ServerSelect
						id="network-server"
						serverId={serverId}
						options={serverOptionsOf(servers)}
						onChange={(server) => onSearchChange({ server })}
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
			{proxy !== undefined ? (
				<>
					<ProxyOnlineChart
						projectId={projectId}
						serverId={proxy.id}
						range={range}
						previousRange={previousRange}
						compare={compare}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
					{serverTable}
				</>
			) : pin === undefined ? (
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
					{serverTable}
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
			{(proxy !== undefined || pin !== undefined) && (
				<>
					<SectionHeading title="Votes" />
					<VoteOverviewCard
						projectId={projectId}
						range={range}
						previousRange={previousRange}
						serverId={serverId}
						site={undefined}
						compare={compare}
						refetchInterval={refetchInterval}
						locale={locale}
						size="default"
					/>
					<SectionHeading title="Domains" />
					<DomainsOverview
						projectId={projectId}
						now={now}
						range={range}
						previousRange={previousRange}
						serverId={serverId}
						compare={compare}
						refetchInterval={refetchInterval}
						locale={locale}
						tableTitle="Domain stats"
						chartSize="default"
					/>
				</>
			)}
		</PageColumn>
	)
}

/**
 * The wide lead panel: online count, selected range peak and 30-day peak over the Players online chart.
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
	const peak30d = useQuery({
		...presenceQuery(
			section.projectId,
			thirtyDayPeakOptions(section.serverId, section.pin)
		),
		refetchInterval: section.refetchInterval,
	})
	const figures = [
		onlineNowStat(section, chart.answer, chart.query),
		peakOnlineStat(chart.answer, chart.query, section.locale),
		peakOnlineStat(peak30d.data, peak30d, section.locale, "Peak 30d"),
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
	const [sessions, perPlayer, duration] = useSessionActivityStats(section)
	return (
		<ListPanel title="Player activity" className="h-full">
			<div className="@container grid flex-1 divide-y">
				<ActivityGroup
					icon={Users}
					total={total}
					items={[newPlayers, returning]}
				/>
				<ActivityGroup
					icon={Clock3}
					total={sessions}
					items={[perPlayer, duration]}
				/>
			</div>
		</ListPanel>
	)
}

function ActivityGroup({
	icon,
	total,
	items,
}: {
	icon: LucideIcon
	total: StatItem
	items: StatItem[]
}) {
	return (
		<dl className="grid content-center gap-x-4 gap-y-5 py-4 @min-[15rem]:grid-cols-2">
			<ActivityFigure item={total} icon={icon} />

			{items.map((item) => (
				<ActivityFigure key={item.label} item={item} />
			))}
		</dl>
	)
}

function ActivityFigure({
	item,
	icon: Icon,
}: {
	item: StatItem
	icon?: LucideIcon
}) {
	return (
		<div className={Icon ? "col-span-full min-w-0" : "min-w-0"}>
			<dt className="flex items-center gap-1.5 text-[13px] text-muted-foreground">
				{Icon && <Icon aria-hidden className="size-4" />}
				{item.label}
			</dt>
			<dd className="mt-1 flex flex-col gap-1">
				{item.pending ? (
					<Skeleton
						aria-busy="true"
						className={Icon ? "h-9 w-20" : "h-7 w-14"}
					/>
				) : (
					<>
						<span
							className={
								Icon
									? "text-3xl font-medium tracking-tight num"
									: "text-xl font-medium num"
							}
						>
							{item.value}
						</span>
						{item.detail !== undefined && (
							<span
								className={
									item.warn
										? "text-xs text-destructive"
										: "text-xs text-muted-foreground"
								}
							>
								{item.detail}
							</span>
						)}
					</>
				)}
			</dd>
		</div>
	)
}
