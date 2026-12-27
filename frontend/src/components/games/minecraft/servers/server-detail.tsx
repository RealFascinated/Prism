import { useState } from "react"
import { PencilIcon } from "lucide-react"
import { Button } from "@/components/ui/button"
import { ServerRenameDialog } from "@/components/games/minecraft/servers/server-rename-dialog"
import { Link } from "@tanstack/react-router"
import { Timestamp } from "@/components/shared/timestamp"
import { useQuery } from "@tanstack/react-query"
import {
	GamePageToolbar,
	useGameAnalyticsRefresh,
} from "@/components/games/game-page-toolbar"
import { GameQueryState } from "@/components/games/game-query-state"
import { useLocale } from "@/components/providers/locale-provider"
import { Badge } from "@/components/ui/badge"
import type { PackPageProps } from "@/lib/games/pack-pages"
import { useMinecraftServers } from "@/lib/queries/servers/servers"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import {
	networkSeriesOptions,
	pinOf,
	presenceQuery,
} from "@/lib/queries/servers/network"
import {
	hasBackendTelemetry,
	isProxySoftware,
	proxyLinkOf,
	proxyLinkText,
	serverStatus,
	softwareLabel,
} from "@/lib/queries/servers/server-analytics"
import { shiftTimeRange } from "@/lib/format/time-range"
import type { MinecraftServer } from "@/lib/queries/servers/servers"
import { playerMetric, tableFigures } from "@/lib/queries/players/players"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import { ProxyOnlineChart } from "@/components/games/minecraft/network/proxy-online-chart"
import { OnlineChartCard } from "@/components/games/minecraft/network/online-histogram"
import {
	onlineNowStat,
	peakOnlineStat,
	presenceStateProps,
} from "@/components/games/minecraft/network/network-stats"
import {
	Facts,
	ListPanel,
	ChartPanel,
	PageColumn,
	PanelGrid,
	SectionHeading,
	type StatItem,
	figure,
} from "@/components/games/minecraft/page-kit"
import { ServerDangerZone } from "@/components/games/minecraft/servers/server-danger-zone"
import { ServerHealth } from "@/components/games/minecraft/servers/server-health"
import { ServerSessions } from "@/components/games/minecraft/servers/server-sessions"
import { ServerStatusBadge } from "@/components/games/minecraft/servers/server-status-badge"
import { ServerWorlds } from "@/components/games/minecraft/servers/server-worlds"
import { serverVisitsQuery } from "@/lib/queries/servers/server-visits"

export type ServerDetailProps = Pick<
	PackPageProps,
	"projectId" | "now" | "search" | "onSearchChange" | "canEditSettings"
> & {
	serverId: string
}

/**
 * The server detail page: one registered server's players online, health, visits, worlds and
 * registration. Every figure is read for this server only. The bottom of the page holds the
 * server's data deletion.
 *
 * @param props the project, the page range and URL state, the viewer's settings access, and the server the route names
 */
export function ServerDetail({
	projectId,
	now,
	search,
	onSearchChange,
	canEditSettings,
	serverId,
}: ServerDetailProps) {
	const locale = useLocale()
	const [renameTarget, setRenameTarget] = useState<MinecraftServer>()
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const refetchInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const {
		active: activeServers,
		archived: archivedServers,
		servers: allServers,
	} = useMinecraftServers(projectId)
	const server = allServers.find((candidate) => candidate.id === serverId)
	// The status clock moves with the server list, so a refresh re-reads "stale" too.
	const statusClock = Math.max(now, activeServers.dataUpdatedAt)
	const isProxy = isProxySoftware(server?.software)
	const proxyLink =
		server === undefined
			? ({ kind: "unlinked" } as const)
			: proxyLinkOf(server, allServers)

	const seriesOptions = networkSeriesOptions(serverId, range)
	const seriesQuery = useQuery({
		...presenceQuery(projectId, seriesOptions),
		enabled: server !== undefined && !isProxy,
		refetchInterval,
	})
	const pin =
		seriesQuery.data === undefined ? undefined : pinOf(seriesQuery.data)
	const visits = useQuery({
		...serverVisitsQuery(projectId, serverId, range),
		enabled: server !== undefined && !isProxy,
		refetchInterval,
	})

	const { loading, refresh } = useGameAnalyticsRefresh(projectId)
	const listsPending = activeServers.isPending || archivedServers.isPending
	const listError = activeServers.error ?? archivedServers.error
	// A proxy has no ticks, heap readings or worlds, so those sections are left out for it.
	const backend = hasBackendTelemetry(server?.software)
	const section = {
		projectId,
		serverId,
		range,
		previousRange,
		compare,
		refetchInterval,
		locale,
	}

	return (
		<PageColumn>
			<GamePageToolbar
				title={server?.name ?? "Server"}
				titleAccessory={
					server === undefined ? undefined : (
						<div className="flex min-w-0 flex-wrap items-center gap-2">
							{canEditSettings && server.deletion_state === "ACTIVE" && (
								<Button
									variant="ghost"
									size="icon-xs"
									aria-label="Rename server"
									title="Rename server"
									onClick={() => setRenameTarget(server)}
								>
									<PencilIcon />
								</Button>
							)}
							<ServerStatusBadge status={serverStatus(server, statusClock)} />
							<Badge variant="secondary">
								{softwareLabel(server.software)}
							</Badge>
							{proxyLink.kind === "linked" && server.proxy_id && (
								<Link
									from="/$orgSlug/$projectSlug/servers/$serverId"
									to="/$orgSlug/$projectSlug/servers/$serverId"
									params={{ serverId: server.proxy_id }}
									search={true}
									className="truncate text-sm text-muted-foreground underline-offset-4 hover:underline"
								>
									via {proxyLink.proxyName}
								</Link>
							)}
						</div>
					)
				}
				comparable
				search={search}
				now={now}
				loading={loading}
				onRefresh={refresh}
				onSearchChange={onSearchChange}
			/>
			{isProxy ? (
				<ProxyOnlineChart {...section} />
			) : server === undefined || pin === undefined ? (
				<ChartPanel size="main">
					{server === undefined ? (
						<GameQueryState
							pending={listsPending}
							error={listError}
							onRetry={() => {
								void activeServers.refetch()
								void archivedServers.refetch()
							}}
							empty={!listsPending && !listError}
							emptyMessage="This server is not registered with this project."
							layout="chart"
						>
							<span />
						</GameQueryState>
					) : (
						<GameQueryState
							{...presenceStateProps(seriesQuery, seriesQuery.data, false)}
							layout="chart"
						>
							<span />
						</GameQueryState>
					)}
				</ChartPanel>
			) : (
				<>
					<OnlineChartCard
						figures={[
							onlineNowStat(
								{ ...section, pin, now },
								seriesQuery.data,
								seriesQuery
							),
							peakOnlineStat(seriesQuery.data, seriesQuery, locale),
							...visitStats(visits, locale),
						]}
						projectId={projectId}
						serverId={serverId}
						pin={pin}
						answer={seriesQuery.data}
						query={seriesQuery}
						range={range}
						previousRange={previousRange}
						compare={compare}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
					{backend && (
						<>
							<SectionHeading title="Performance" />
							<ServerHealth {...section} server={server} />
						</>
					)}
					<ServerSessions {...section} pin={pin} />
					{backend && <ServerWorlds {...section} />}
				</>
			)}
			{server !== undefined && (isProxy || pin !== undefined) && (
				<>
					<SectionHeading title="Server" />
					<PanelGrid columns={2}>
						<RegistrationCard
							server={server}
							proxy={proxyLinkText(proxyLink)}
						/>
					</PanelGrid>
				</>
			)}
			{server !== undefined && (
				<ServerDangerZone
					projectId={projectId}
					server={server}
					canEditSettings={canEditSettings}
				/>
			)}
			{renameTarget && renameTarget.id === serverId && (
				<ServerRenameDialog
					projectId={projectId}
					server={renameTarget}
					onClose={() => setRenameTarget(undefined)}
				/>
			)}
		</PageColumn>
	)
}

/**
 * The visit figures of the strip: visits with visits per player, and the average visit length
 * with its median.
 *
 * @param query the server's visits query
 * @param locale the page locale
 */
function visitStats(
	query: {
		data: GameAnalyticsResponse | undefined
		isPending: boolean
		error: unknown
	},
	locale: string
): StatItem[] {
	const figures = tableFigures(query.data)
	const valueOf = (metric: string) => figures.get(metric) ?? null
	const failed = query.error !== null && query.error !== undefined
	const perPlayer = valueOf(playerMetric.sessionsPerActor)
	const median = valueOf(playerMetric.medianSessionMs)
	return [
		{
			label: "Visits",
			pending: query.isPending,
			value: figure(valueOf(playerMetric.sessions), "number", 0, locale),
			detail: failed
				? "Could not load."
				: perPlayer === null
					? undefined
					: `${figure(perPlayer, "number", 1, locale)} per player`,
			warn: failed,
		},
		{
			label: "Average visit",
			pending: query.isPending,
			value: figure(
				valueOf(playerMetric.avgSessionMs),
				"duration_ms",
				0,
				locale
			),
			detail:
				median === null
					? undefined
					: `Median ${figure(median, "duration_ms", 0, locale)}`,
		},
	]
}

/**
 * The registration facts of a server: its software, versions, when it was first and last seen, and
 * its proxy. The status sits beside the page title.
 *
 * @param props.server the registered server
 * @param props.proxy the proxy column text of the server
 */
function RegistrationCard({
	server,
	proxy,
}: {
	server: MinecraftServer
	proxy: string
}) {
	const dateOf = (value: string | undefined) =>
		value ? <Timestamp value={value} /> : "–"
	return (
		<ListPanel title="Details" className="h-full">
			<Facts
				items={[
					{ label: "Software", value: softwareLabel(server.software) },
					{ label: "Game version", value: server.game_version ?? "–" },
					{ label: "Plugin version", value: server.plugin_version },
					{ label: "First seen", value: dateOf(server.first_seen) },
					{ label: "Last seen", value: dateOf(server.last_seen) },
					...(hasBackendTelemetry(server.software)
						? [{ label: "Proxy", value: proxy }]
						: []),
				]}
			/>
		</ListPanel>
	)
}
