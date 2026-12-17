import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
import { PageHeader } from "@/components/page-header"
import { Card, CardContent } from "@/components/ui/card"
import { formatDateTime } from "@/lib/format"
import type { PackPageProps } from "@/lib/pack-pages"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import {
	networkSeriesOptions,
	pinOf,
	presenceQuery,
} from "@/lib/queries/network"
import {
	proxyLinkOf,
	proxyLinkText,
	serverStatus,
	serverStatusLabels,
	softwareLabel,
} from "@/lib/queries/server-analytics"
import {
	minecraftServersQuery,
	type MinecraftServer,
} from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import { OnlineChartCard } from "./online-histogram"
import { OnlineNowCard, presenceStateProps } from "./network-stats"
import { Figures, PlayerCard } from "./player-activity"
import { ServerDangerZone } from "./server-danger-zone"
import { ServerHealth } from "./server-health"
import { ServerSessions } from "./server-sessions"
import { ServerWorlds } from "./server-worlds"

/** The props of the server detail page: the page's shared props and the server the route names. */
export type ServerDetailProps = Pick<
	PackPageProps,
	"projectId" | "now" | "search" | "onSearchChange" | "canEditSettings"
> & {
	serverId: string
}

/**
 * The server detail page: one registered server's registration, online count and peak, health,
 * worlds and mobs, and visits. Every figure is read for this server only. The bottom of the page holds
 * the server's data deletion.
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
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const refetchInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const server = [
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	].find((candidate) => candidate.id === serverId)

	const seriesOptions = networkSeriesOptions(serverId, range)
	const seriesQuery = useQuery({
		...presenceQuery(projectId, seriesOptions),
		refetchInterval,
	})
	const pin =
		seriesQuery.data === undefined ? undefined : pinOf(seriesQuery.data)

	const gameAnalyticsKey = ["projects", projectId, "game-analytics"] as const
	const loading = useIsFetching({ queryKey: gameAnalyticsKey }) > 0
	const listsPending = activeServers.isPending || archivedServers.isPending
	const listError = activeServers.error ?? archivedServers.error

	return (
		<div className="flex flex-col gap-4">
			<PageHeader title={server?.name ?? ""} />
			<GamePageToolbar
				search={search}
				now={now}
				loading={loading}
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: gameAnalyticsKey })
				}
				onSearchChange={onSearchChange}
			/>
			{server === undefined ? (
				<Card>
					<CardContent>
						<GameQueryState
							pending={listsPending}
							error={listError}
							onRetry={() => {
								void activeServers.refetch()
								void archivedServers.refetch()
							}}
							empty={!listsPending && !listError}
							emptyMessage="This server is not registered with this project."
						>
							<span />
						</GameQueryState>
					</CardContent>
				</Card>
			) : (
				<>
					<div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
						<RegistrationCard
							server={server}
							proxy={proxyLinkText(
								proxyLinkOf(server, [
									...(activeServers.data ?? []),
									...(archivedServers.data ?? []),
								])
							)}
							now={now}
							locale={locale}
						/>
						{pin === undefined ? (
							<Card>
								<CardContent>
									<GameQueryState
										{...presenceStateProps(
											seriesQuery,
											seriesQuery.data,
											false
										)}
									>
										<span />
									</GameQueryState>
								</CardContent>
							</Card>
						) : (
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
						)}
					</div>
					{pin !== undefined && (
						<OnlineChartCard
							projectId={projectId}
							serverId={serverId}
							pin={pin}
							answer={seriesQuery.data}
							query={seriesQuery}
							range={range}
							previousRange={previousRange}
							compare={compare}
							onCompareChange={(next) => onSearchChange({ compare: next })}
							refetchInterval={refetchInterval}
							locale={locale}
						/>
					)}
					<ServerHealth
						projectId={projectId}
						server={server}
						serverId={serverId}
						range={range}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
					<ServerWorlds
						projectId={projectId}
						server={server}
						serverId={serverId}
						range={range}
						refetchInterval={refetchInterval}
						locale={locale}
					/>
					{pin !== undefined && (
						<ServerSessions
							projectId={projectId}
							serverId={serverId}
							range={range}
							pin={pin}
							refetchInterval={refetchInterval}
							locale={locale}
						/>
					)}
				</>
			)}
			{server !== undefined && (
				<ServerDangerZone
					projectId={projectId}
					server={server}
					canEditSettings={canEditSettings}
				/>
			)}
		</div>
	)
}

/**
 * The registration facts of a server: its software, versions, when it was first and last seen, and
 * whether it is archived or has stopped reporting. A stale registration is named, never hidden.
 *
 * @param props.server the registered server
 * @param props.proxy the proxy column text of the server
 * @param props.now the time the status is read at, epoch milliseconds
 * @param props.locale the locale dates are formatted in
 */
function RegistrationCard({
	server,
	proxy,
	now,
	locale,
}: {
	server: MinecraftServer
	proxy: string
	now: number
	locale: string
}) {
	const status = serverStatus(server, now)
	return (
		<PlayerCard title="Server">
			<Figures
				items={[
					{ label: "Status", value: serverStatusLabels[status] },
					{ label: "Software", value: softwareLabel(server.software ?? "") },
					{ label: "Game version", value: server.game_version ?? "–" },
					{ label: "Plugin version", value: server.plugin_version ?? "–" },
					{
						label: "First seen",
						value: server.first_seen
							? formatDateTime(server.first_seen, locale)
							: "–",
					},
					{
						label: "Last seen",
						value: server.last_seen
							? formatDateTime(server.last_seen, locale)
							: "–",
					},
					{ label: "Proxy", value: proxy },
				]}
			/>
		</PlayerCard>
	)
}
