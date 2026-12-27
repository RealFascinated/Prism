import { ServerRenameDialog } from "@/components/games/minecraft/servers/server-rename-dialog"
import { useServerQueries } from "@/components/games/minecraft/servers/use-server-queries"
import { Timestamp } from "@/components/shared/timestamp"
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useMemo, useState } from "react"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { FilterChips } from "@/components/shared/filter-chips"
import { GamePageToolbar } from "@/components/games/game-page-toolbar"
import { GameQueryState } from "@/components/games/game-query-state"
import { useLocale } from "@/components/providers/locale-provider"
import { Button } from "@/components/ui/button"
import { DropdownMenuItem } from "@/components/ui/dropdown-menu"
import { ServersTable } from "@/components/games/minecraft/servers/servers-table"
import { errorMessage } from "@/lib/http/api-error"
import { narrowRows } from "@/lib/games/game-values"
import {
	bucketSecondsOf,
	isPresenceStale,
	lowestTick,
} from "@/lib/games/network-stats"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import type { PackPageProps } from "@/lib/games/pack-pages"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import {
	networkSeriesOptions,
	pinOf,
	presenceQuery,
} from "@/lib/queries/servers/network"
import { cardQueryState } from "@/lib/queries/games/card-state"
import { playerScope } from "@/lib/queries/players/players"
import {
	buildServerRows,
	countOptions,
	latestByServer,
	isProxySoftware,
	proxyOnlineNowQuery,
	proxyOnlineComparisonQuery,
	serverOnlineCounts,
	resolveAt,
	telemetryMetrics,
	type ServerRow,
	type ServerTelemetry,
	scopeRowsToServer,
	serverMetric,
	serverStatusLabels,
	seriesByServer,
	serverTelemetryQuery,
	softwareLabel,
} from "@/lib/queries/servers/server-analytics"
import {
	useMinecraftServers,
	type MinecraftServer,
	setMinecraftServerArchived,
} from "@/lib/queries/servers/servers"
import { shiftTimeRange } from "@/lib/format/time-range"
import {
	ServerComparison,
	type ComparisonSeries,
} from "@/components/games/minecraft/servers/server-comparison"
import {
	serverRowLabel,
	setServerLabels,
} from "@/components/games/minecraft/servers/server-labels"
import {
	figure,
	PageColumn,
	PanelGrid,
	TablePanel,
} from "@/components/games/minecraft/page-kit"

/**
 * The Servers page: every registered server with its status and tick rate, the comparison chart
 * over the page range, and archive and unarchive for administrators. Telemetry is per server;
 * nothing is summed or averaged across servers.
 *
 * @param props the project, the page range and URL state from the route
 */
export function ServersPage({
	projectId,
	now,
	search,
	onSearchChange,
	canEditSettings,
}: PackPageProps) {
	const locale = useLocale()
	const [renameTarget, setRenameTarget] = useState<MinecraftServer>()
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const refreshInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const [softwareChoice, setSoftwareChoice] = useState<string[]>([])
	const [statusChoice, setStatusChoice] = useState<string[]>([])
	const [archiveTarget, setArchiveTarget] = useState<MinecraftServer>()

	const {
		active: activeServers,
		archived: archivedServers,
		servers,
	} = useMinecraftServers(projectId)
	// Labels are read while the rows render, so they must follow the list that was just loaded:
	// an archived or renamed server otherwise keeps its old label until the next navigation.
	useMemo(() => setServerLabels(servers), [servers])
	// Reads the target from the loaded list, so a refresh after a stale-revision failure gives the dialog the new revision.
	const currentArchiveTarget =
		archiveTarget &&
		(servers.find((server) => server.id === archiveTarget.id) ?? archiveTarget)

	const latestQueries = useServerQueries({
		queries: telemetryMetrics.map((metric) => ({
			...serverTelemetryQuery(projectId, metric, range, "latest"),
			refetchInterval: refreshInterval,
		})),
	})
	const seriesQueries = useServerQueries({
		queries: telemetryMetrics.map((metric) => ({
			...serverTelemetryQuery(projectId, metric, range, "series"),
			refetchInterval: refreshInterval,
		})),
	})
	const networkOnlineQuery = useQuery({
		...presenceQuery(projectId, networkSeriesOptions(undefined, range)),
		refetchInterval: refreshInterval,
	})
	const onlinePin =
		networkOnlineQuery.data === undefined
			? undefined
			: pinOf(networkOnlineQuery.data)
	// The per-server counts read the network answer's pin, so every row and the network row share one instant.
	const serverOnlineQuery = useQuery({
		...presenceQuery(projectId, {
			template: playerScope(undefined),
			range,
			presence: { measure: "presence_series", group_by: "server" },
			interval: "auto",
			pin: onlinePin,
		}),
		enabled: onlinePin !== undefined,
		refetchInterval: refreshInterval,
	})
	const proxyOnline = useQuery({
		...proxyOnlineNowQuery(projectId),
		enabled: servers.some((server) => isProxySoftware(server.software)),
		refetchInterval: refreshInterval,
	})
	const onlineByServer = serverOnlineCounts(
		servers,
		serverOnlineQuery.data,
		proxyOnline.data
	)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const previousQueries = useServerQueries({
		queries: telemetryMetrics.map((metric) => ({
			...serverTelemetryQuery(
				projectId,
				metric,
				previousRange ?? range,
				"series"
			),
			enabled: compare && previousRange !== null,
		})),
	})
	const previousOnlineQuery = useQuery({
		...presenceQuery(projectId, {
			template: playerScope(undefined),
			range: previousRange ?? range,
			presence: { measure: "presence_series", group_by: "server" },
			interval: "auto",
			pin: onlinePin,
		}),
		enabled: compare && previousRange !== null && onlinePin !== undefined,
	})

	// The status clock moves with the newest answer, so a refresh re-reads "stale" too.
	const clock = Math.max(
		now,
		...[...latestQueries, ...seriesQueries].map((query) => query.dataUpdatedAt)
	)
	const onlineStale =
		onlinePin !== undefined &&
		isPresenceStale(Date.parse(onlinePin.asOf), clock)
	const telemetry: ServerTelemetry = { latest: {}, series: {} }
	telemetryMetrics.forEach((metric, index) => {
		const latest = latestQueries[index].data
		if (latest) {
			telemetry.latest[metric] = latestByServer(latest)
		}
		const series = seriesQueries[index].data
		if (series) {
			telemetry.series[metric] = seriesByServer(series)
		}
	})
	const rows = buildServerRows(servers, clock, telemetry)
	const rowsInScope = scopeRowsToServer(rows, search.server)
	const proxyRows = rowsInScope.filter((row) => isProxySoftware(row.software))
	const showsProxies = proxyRows.length > 0
	const showsBackends =
		!showsProxies || rowsInScope.some((row) => !isProxySoftware(row.software))
	const proxyHistory = useQuery({
		...proxyOnlineComparisonQuery(projectId, range),
		enabled: showsProxies,
		refetchInterval: refreshInterval,
	})
	const previousProxyHistory = useQuery({
		...proxyOnlineComparisonQuery(projectId, previousRange ?? range),
		enabled: showsProxies && compare && previousRange !== null,
	})

	const visibleRows = deletedLast(
		narrowRows(
			narrowRows(rowsInScope, (row) => row.software, softwareChoice),
			(row) => row.status,
			statusChoice
		)
	)
	const unarchiveMutation = useMutation({
		mutationFn: (server: MinecraftServer) =>
			setMinecraftServerArchived(queryClient, projectId, server, false),
	})

	const serverQueries = [activeServers, archivedServers]
	const onlineQueries = [
		networkOnlineQuery,
		serverOnlineQuery,
		...(showsProxies ? [proxyOnline, proxyHistory] : []),
		...(showsProxies && compare && previousRange !== null
			? [previousProxyHistory]
			: []),
	]
	const anyFetching = [
		...serverQueries,
		...latestQueries,
		...seriesQueries,
		...onlineQueries,
	].some((query) => query.isFetching)
	const refreshAll = () => {
		for (const query of [
			...serverQueries,
			...latestQueries,
			...seriesQueries,
			...previousQueries,
			...onlineQueries,
			previousOnlineQuery,
		]) {
			void query.refetch()
		}
	}

	const comparisonTimestamps =
		seriesQueries.find((query) => query.data)?.data?.timestamps ?? []
	const chartRows = rowsInScope.filter((row) => row.tickMetric !== undefined)
	const bucketCount = comparisonTimestamps.length
	const tickSeries: ComparisonSeries[] = chartRows.map((row) => ({
		name: serverRowLabel(row).name,
		values: row.tickSeries,
		previousValues: alignedValues(
			previousQueries[
				telemetryMetrics.indexOf(row.tickMetric ?? serverMetric.tps)
			]?.data,
			row.id,
			bucketCount
		),
	}))
	const msptIndex = telemetryMetrics.indexOf(serverMetric.mspt)
	const msptSeries: ComparisonSeries[] = chartRows.map((row) => ({
		name: serverRowLabel(row).name,
		values: alignedValues(seriesQueries[msptIndex]?.data, row.id, bucketCount),
		previousValues: alignedValues(
			previousQueries[msptIndex]?.data,
			row.id,
			bucketCount
		),
	}))
	const onlineTimestamps = (
		serverOnlineQuery.data?.presence?.timestamps ?? []
	).map((milliseconds) => milliseconds / 1000)
	const previousOnline = new Map(
		(previousOnlineQuery.data?.presence?.series ?? []).map((series) => [
			series.group?.server,
			series.ccu,
		])
	)
	const onlineSeries: ComparisonSeries[] = (
		serverOnlineQuery.data?.presence?.series ?? []
	).flatMap((series) => {
		const serverId = series.group?.server
		if (
			serverId === undefined ||
			!rowsInScope.some(
				(row) => row.id === serverId && !isProxySoftware(row.software)
			)
		) {
			return []
		}
		const row = rows.find((candidate) => candidate.id === serverId)
		return [
			{
				name: row === undefined ? serverId : serverRowLabel(row).name,
				values: series.ccu,
				previousValues: Array.from(
					{ length: onlineTimestamps.length },
					(_, bucket) => previousOnline.get(serverId)?.[bucket] ?? null
				),
			},
		]
	})
	const proxyTimestamps = proxyHistory.data?.timestamps ?? []
	const proxySeries = proxyRows.map((row) => ({
		name: serverRowLabel(row).name,
		values: alignedValues(proxyHistory.data, row.id, proxyTimestamps.length),
		previousValues: alignedValues(
			previousProxyHistory.data,
			row.id,
			proxyTimestamps.length
		),
	}))

	const truncated = [...latestQueries, ...seriesQueries].some(
		(query) => query.data !== undefined && query.data.truncated === true
	)
	const tickNotices = [...(truncated ? ["Some servers are not shown."] : [])]
	const instants = resolveAt(range, new Date(clock))
	const chartFrom = Math.floor(instants.from.getTime() / 1000)
	const chartTo = Math.floor(instants.to.getTime() / 1000)
	const telemetryState = (index: number) => ({
		pending: seriesQueries[index].isPending,
		error: seriesQueries[index].error,
		onRetry: () => void seriesQueries[index].refetch(),
	})
	// A proxy has no ticks, so the tick charts show only while a backend server is in scope.
	const showsTicks = activeServers.isPending || chartRows.length > 0

	const softwareOptions = countOptions(
		rowsInScope,
		(row) => row.software,
		softwareLabel
	)
	const statusOptions = countOptions(
		rowsInScope,
		(row) => row.status,
		(status) => serverStatusLabels[status]
	)
	const lowest = lowestTick(
		chartRows.map((row) => ({
			serverId: row.id,
			tick: row.tickValue,
		}))
	)
	const lowestRow = rows.find((row) => row.id === lowest?.serverId)
	const counted = rowsInScope.filter(
		(row) => row.status === "reporting" || row.status === "stale"
	)
	const onlineState = cardQueryState([networkOnlineQuery, serverOnlineQuery])
	const busiest = rowsInScope
		.filter((row) => !isProxySoftware(row.software))
		.map((row) => ({
			row,
			online: onlineByServer.get(row.id) ?? null,
		}))
		.filter((entry) => entry.online !== null)
		.sort((first, second) => (second.online ?? 0) - (first.online ?? 0))
		.at(0)
	const slowest = chartRows
		.filter((row) => row.msptValue !== null)
		.sort((first, second) => (second.msptValue ?? 0) - (first.msptValue ?? 0))
		.at(0)

	const comparisonChartProps = {
		timestamps: comparisonTimestamps,
		bucketSeconds: bucketSecondsOf(comparisonTimestamps, chartFrom, chartTo),
		from: chartFrom,
		to: chartTo,
		compare,
		decimals: 1,
		locale,
	}

	return (
		<PageColumn>
			<GamePageToolbar
				title="Servers"
				comparable
				search={search}
				now={clock}
				loading={anyFetching}
				onRefresh={refreshAll}
				onSearchChange={onSearchChange}
			/>
			<TablePanel
				title="Servers"
				action={
					<div className="flex flex-wrap items-center gap-1.5">
						<FilterChips
							label="Software"
							options={softwareOptions}
							selected={softwareChoice}
							onChange={setSoftwareChoice}
						/>
						<FilterChips
							label="Status"
							options={statusOptions}
							selected={statusChoice}
							onChange={setStatusChoice}
						/>
						{search.server !== undefined && (
							<Button
								variant="ghost"
								size="sm"
								onClick={() => onSearchChange({ server: undefined })}
							>
								Show all servers
							</Button>
						)}
					</div>
				}
			>
				<GameQueryState
					layout="table"
					pending={serverQueries.some((query) => query.isPending)}
					error={serverQueries.find((query) => query.error)?.error}
					onRetry={() =>
						serverQueries.forEach((query) => {
							if (query.error) {
								void query.refetch()
							}
						})
					}
					empty={visibleRows.length === 0}
					emptyMessage={
						servers.length
							? "No servers match these filters."
							: "No servers have registered with this project yet."
					}
				>
					<ServersTable
						search={search}
						rows={visibleRows}
						onlineByServer={onlineByServer}
						locale={locale}
						renderAction={
							canEditSettings
								? (row) => {
										const archived = row.status === "archived"
										return (
											<>
												{row.server.deletion_state === "ACTIVE" && (
													<DropdownMenuItem
														onClick={() => setRenameTarget(row.server)}
													>
														Rename
													</DropdownMenuItem>
												)}
												<DropdownMenuItem
													disabled={archived && unarchiveMutation.isPending}
													onClick={() => {
														if (archived) {
															unarchiveMutation.mutate(row.server)
														} else {
															setArchiveTarget(row.server)
														}
													}}
												>
													{archived ? "Unarchive" : "Archive"}
												</DropdownMenuItem>
											</>
										)
									}
								: undefined
						}
					/>
					{unarchiveMutation.error && (
						<p role="alert" className="px-4 py-3 text-sm text-destructive">
							{errorMessage(unarchiveMutation.error)}
						</p>
					)}
				</GameQueryState>
			</TablePanel>
			<ConfirmDialog
				open={archiveTarget !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setArchiveTarget(undefined)
					}
				}}
				title="Archive this server?"
				description={`${currentArchiveTarget?.name ?? "This server"} leaves the active server list and stops reporting until you unarchive it.`}
				confirmLabel="Archive"
				onConfirm={() =>
					currentArchiveTarget === undefined
						? Promise.resolve()
						: setMinecraftServerArchived(
								queryClient,
								projectId,
								currentArchiveTarget,
								true
							)
				}
			/>
			{showsBackends && (
				<ServerComparison
					figures={[
						{
							label: "Servers reporting",
							pending: activeServers.isPending,
							value: figure(
								counted.filter((row) => row.status === "reporting").length,
								"number",
								0,
								locale
							),
							detail: `of ${figure(counted.length, "number", 0, locale)}`,
						},
						{
							label: "Most online",
							pending: onlineState.pending,
							value: onlineState.unavailable
								? "–"
								: figure(busiest?.online ?? null, "number", 0, locale),
							detail: onlineState.unavailable ? (
								"Could not load."
							) : onlineStale ? (
								<>
									No data since <Timestamp value={onlinePin.asOf} />
								</>
							) : busiest === undefined ? undefined : (
								serverRowLabel(busiest.row).name
							),
							warn: onlineState.unavailable || onlineStale,
						},
						{
							label: "Lowest TPS",
							pending: latestQueries.some((query) => query.isPending),
							value: figure(lowest?.tick ?? null, "number", 1, locale),
							detail:
								lowestRow === undefined
									? undefined
									: serverRowLabel(lowestRow).name,
						},
						{
							label: "Highest average MSPT",
							pending: latestQueries.some((query) => query.isPending),
							value: figure(slowest?.msptValue ?? null, "number", 1, locale),
							detail:
								slowest === undefined
									? undefined
									: serverRowLabel(slowest).name,
						},
					]}
					title="Players online by server"
					size="main"
					series={onlineSeries}
					timestamps={onlineTimestamps}
					bucketSeconds={bucketSecondsOf(onlineTimestamps, chartFrom, chartTo)}
					from={chartFrom}
					to={chartTo}
					compare={compare}
					decimals={0}
					locale={locale}
					pending={serverOnlineQuery.isPending}
					error={serverOnlineQuery.error ?? networkOnlineQuery.error}
					onRetry={onlineState.onRetry}
					emptyMessage="No players online in this range."
				/>
			)}
			{showsProxies && (
				<ServerComparison
					title="Players online by proxy"
					size="main"
					series={proxySeries}
					timestamps={proxyTimestamps}
					bucketSeconds={bucketSecondsOf(proxyTimestamps, chartFrom, chartTo)}
					from={chartFrom}
					to={chartTo}
					compare={compare && previousProxyHistory.data !== undefined}
					decimals={0}
					locale={locale}
					pending={proxyHistory.isPending}
					error={proxyHistory.error}
					onRetry={() => void proxyHistory.refetch()}
					emptyMessage="No proxy player counts reported in this range."
				/>
			)}
			{showsTicks && (
				<PanelGrid columns={2}>
					<ServerComparison
						{...comparisonChartProps}
						title="TPS"
						series={tickSeries}
						{...telemetryState(
							telemetryMetrics.indexOf(
								chartRows[0]?.tickMetric ?? serverMetric.tps
							)
						)}
						emptyMessage="No TPS data in this range."
						notices={tickNotices}
					/>
					<ServerComparison
						{...comparisonChartProps}
						title="Average MSPT"
						series={msptSeries}
						{...telemetryState(msptIndex)}
						emptyMessage="No MSPT data in this range."
					/>
				</PanelGrid>
			)}
			{renameTarget && (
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
 * The rows with deleted servers after every other row, so the Deleted group sits at the end of the list.
 * The order within each group is kept.
 *
 * @param rows the rows to order
 */
function deletedLast(rows: readonly ServerRow[]): ServerRow[] {
	return [
		...rows.filter((row) => row.status !== "deleted"),
		...rows.filter((row) => row.status === "deleted"),
	]
}

/**
 * One server's values from a telemetry series, padded or cut to the current bucket count so they
 * line up by position. Empty buckets when the answer has not loaded.
 *
 * @param response the telemetry series answer, if it has loaded
 * @param serverId the server to read
 * @param bucketCount the number of buckets in the current period
 */
function alignedValues(
	response: GameAnalyticsResponse | undefined,
	serverId: string,
	bucketCount: number
): (number | null)[] {
	const values = response ? (seriesByServer(response).get(serverId) ?? []) : []
	return Array.from(
		{ length: bucketCount },
		(_, bucket) => values[bucket] ?? null
	)
}
