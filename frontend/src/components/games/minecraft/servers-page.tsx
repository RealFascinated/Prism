import {
	useMutation,
	useQueries,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query"
import { Fragment, useMemo, useState } from "react"
import { FilterChips } from "@/components/filter-chips"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
import { PageHeader } from "@/components/page-header"
import { type RowDetail, RowDrawer } from "@/components/row-drawer"
import { Sparkline } from "@/components/sparkline"
import { Button } from "@/components/ui/button"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { errorMessage } from "@/lib/api-error"
import {
	dimensionLabelText,
	resolveDimensionLabel,
	type DimensionLabel,
} from "@/lib/dimension-labels"
import { formatDateTime } from "@/lib/format"
import { formatValue } from "@/lib/formats"
import { narrowRows } from "@/lib/game-values"
import { isPresenceStale } from "@/lib/network-stats"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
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
import { playerScope } from "@/lib/queries/players"
import {
	buildServerRows,
	buildUnlinkedRows,
	countOptions,
	isTelemetryTruncated,
	latestByServer,
	proxyLinkText,
	resolveAt,
	type ServerMetric,
	type ServerRow,
	type ServerTelemetry,
	scopeRowsToServer,
	serverMetric,
	serverStatusLabels,
	seriesByServer,
	serverTelemetryQuery,
	softwareLabel,
} from "@/lib/queries/server-analytics"
import {
	type MinecraftServer,
	minecraftServersQuery,
	setMinecraftServerArchived,
	unlinkedProxyBackendsQuery,
} from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import { ServerComparison, type ComparisonSeries } from "./server-comparison"
import { setServerLabels } from "./server-labels"

/** The gauges the page reads, in the order their queries are issued. */
const telemetryMetrics: ServerMetric[] = [
	serverMetric.tps,
	serverMetric.regionTpsMin,
	serverMetric.mspt,
]

/**
 * The Servers page: every registered server with its status and tick rate, the comparison chart
 * over the page range, and archive and restore for administrators. Telemetry is per server;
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
	onOpenServer,
}: PackPageProps & { onOpenServer: (serverId: string) => void }) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const refreshInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const [softwareChoice, setSoftwareChoice] = useState<string[]>([])
	const [statusChoice, setStatusChoice] = useState<string[]>([])
	const [openServerId, setOpenServerId] = useState<string | null>(null)

	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const unlinkedQuery = useQuery(unlinkedProxyBackendsQuery(projectId))
	const servers = [
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	]
	// Labels are read while the rows render, so they must follow the list that was just loaded:
	// an archived or renamed server otherwise keeps its old label until the next navigation.
	useMemo(
		() =>
			setServerLabels([
				...(activeServers.data ?? []),
				...(archivedServers.data ?? []),
			]),
		[activeServers.data, archivedServers.data]
	)

	const latestQueries = useQueries({
		queries: telemetryMetrics.map((metric) => ({
			...serverTelemetryQuery(projectId, metric, range, "latest"),
			refetchInterval: refreshInterval,
		})),
	})
	const seriesQueries = useQueries({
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
	const networkOnline = networkOnlineQuery.data?.presence?.series?.[0]
	const onlineByServer = new Map<
		string,
		{ current: number | null; values: (number | null)[] }
	>()
	for (const series of serverOnlineQuery.data?.presence?.series ?? []) {
		const serverId = series.group?.server
		if (serverId !== undefined) {
			onlineByServer.set(serverId, {
				current: series.current ?? null,
				values: series.ccu ?? [],
			})
		}
	}
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const previousQueries = useQueries({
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
	const rows = [
		...buildServerRows(servers, clock, telemetry),
		...buildUnlinkedRows(unlinkedQuery.data ?? []),
	]
	const labelOf = (row: ServerRow): DimensionLabel =>
		resolveDimensionLabel("server", row.id) ?? { name: row.name }
	const rowsInScope = scopeRowsToServer(rows, search.server)
	const visibleRows = deletedLast(
		narrowRows(
			narrowRows(rowsInScope, (row) => row.software, softwareChoice),
			(row) => row.status,
			statusChoice
		)
	)
	const openRow = rows.find((row) => row.id === openServerId)
	// The Deleted group's header row spans every column of the table.
	const columnCount = canEditSettings ? 11 : 10
	const registeredInScope = rowsInScope.filter(
		(row) => row.server !== undefined
	)

	const archiveMutation = useMutation({
		mutationFn: ({
			server,
			archived,
		}: {
			server: MinecraftServer
			archived: boolean
		}) => setMinecraftServerArchived(queryClient, projectId, server, archived),
	})

	const serverQueries = [activeServers, archivedServers, unlinkedQuery]
	const onlineQueries = [networkOnlineQuery, serverOnlineQuery]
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
		]) {
			void query.refetch()
		}
	}

	const comparisonTimestamps =
		seriesQueries.find((query) => query.data)?.data?.timestamps ?? []
	const chartRows = rowsInScope.filter((row) => row.tickMetric !== undefined)
	const comparisonSeries: ComparisonSeries[] = chartRows.map((row) => ({
		name: dimensionLabelText(labelOf(row)),
		values: row.tickSeries,
		previousValues: previousValuesOf(
			row,
			previousQueries,
			comparisonTimestamps.length
		),
	}))
	const truncated = [...latestQueries, ...seriesQueries].some(
		(query) => query.data !== undefined && isTelemetryTruncated(query.data)
	)
	const notices = [
		...(onlineStale ? ["Online counts are stale."] : []),
		...(truncated
			? [
					"Some servers are not shown: the range has more servers than the query returns.",
				]
			: []),
		...(rowsInScope.some((row) => row.software === "folia")
			? ["Folia servers show their lowest region TPS, not a global TPS."]
			: []),
	]
	const instants = resolveAt(range, new Date(clock))

	const softwareOptions = countOptions(
		registeredInScope,
		(row) => row.software,
		softwareLabel
	)
	const statusOptions = countOptions(
		rowsInScope,
		(row) => row.status,
		(status) => serverStatusLabels[status]
	)

	return (
		<div className="flex flex-col gap-4">
			<PageHeader title="Servers" />
			<GamePageToolbar
				search={search}
				now={clock}
				loading={anyFetching}
				onRefresh={refreshAll}
				onSearchChange={onSearchChange}
			/>

			<section className="flex flex-col gap-3">
				<h2 className="text-base font-semibold">Server comparison</h2>
				<ServerComparison
					series={comparisonSeries}
					timestamps={comparisonTimestamps}
					bucketSeconds={bucketSecondsOf(comparisonTimestamps)}
					from={Math.floor(instants.from.getTime() / 1000)}
					to={Math.floor(instants.to.getTime() / 1000)}
					compare={compare}
					onCompareChange={(next) => onSearchChange({ compare: next })}
					locale={locale}
					pending={seriesQueries.some((query) => query.isPending)}
					error={seriesQueries.find((query) => query.error)?.error}
					onRetry={() =>
						seriesQueries.forEach((query) => {
							if (query.error) {
								void query.refetch()
							}
						})
					}
					notices={notices}
					unavailablePlugin={
						registeredInScope.length > 0 && chartRows.length === 0
							? "Paper"
							: undefined
					}
				/>
			</section>

			<section className="flex flex-col gap-3">
				<div className="flex flex-wrap items-center justify-between gap-2">
					<h2 className="text-base font-semibold">Servers</h2>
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
				<div className="flex flex-col gap-2">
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
				</div>
				<GameQueryState
					pending={serverQueries.some((query) => query.isPending)}
					error={serverQueries.find((query) => query.error)?.error}
					onRetry={() =>
						serverQueries.forEach((query) => {
							if (query.error) {
								void query.refetch()
							}
						})
					}
					empty={servers.length === 0 && rows.length === 0}
					emptyMessage="No servers have registered with this project yet."
				>
					<div className="overflow-x-auto">
						<Table>
							<TableHeader>
								<TableRow>
									<TableHead>Server</TableHead>
									<TableHead>Software</TableHead>
									<TableHead>Status</TableHead>
									<TableHead>Proxy</TableHead>
									<TableHead>Last seen</TableHead>
									<TableHead className="text-right">Online now</TableHead>
									<TableHead>Online</TableHead>
									<TableHead className="text-right">TPS</TableHead>
									<TableHead className="text-right">MSPT</TableHead>
									<TableHead>Trend</TableHead>
									{canEditSettings && <TableHead />}
								</TableRow>
							</TableHeader>
							<TableBody>
								<TableRow>
									<TableCell className="font-medium">Network</TableCell>
									<TableCell />
									<TableCell />
									<TableCell />
									<TableCell />
									<TableCell className="text-right tabular-nums">
										{figure(networkOnline?.current ?? null, locale, 0)}
									</TableCell>
									<TableCell>
										<Sparkline
											values={networkOnline?.ccu ?? []}
											label="Network players online over the range"
										/>
									</TableCell>
									<TableCell />
									<TableCell />
									<TableCell />
									{canEditSettings && <TableCell />}
								</TableRow>
								{visibleRows.map((row, index) => (
									<Fragment key={row.id}>
										{row.status === "deleted" &&
											visibleRows[index - 1]?.status !== "deleted" && (
												<TableRow>
													<TableCell
														colSpan={columnCount}
														className="text-muted-foreground"
													>
														Deleted
													</TableCell>
												</TableRow>
											)}
										<TableRow
											className="cursor-pointer"
											onClick={() => setOpenServerId(row.id)}
										>
											<TableCell>
												<span className="font-medium">{labelOf(row).name}</span>
												<span className="ml-2 text-xs text-muted-foreground">
													{row.id.slice(-8)}
												</span>
											</TableCell>
											<TableCell>
												{row.server ? softwareLabel(row.software) : "–"}
											</TableCell>
											<TableCell>{serverStatusLabels[row.status]}</TableCell>
											<TableCell>{proxyLinkText(row.proxyLink)}</TableCell>
											<TableCell className="whitespace-nowrap">
												{row.server?.last_seen
													? formatDateTime(row.server.last_seen, locale)
													: "–"}
											</TableCell>
											<TableCell className="text-right tabular-nums">
												{row.server
													? figure(
															onlineByServer.get(row.id)?.current ?? null,
															locale,
															0
														)
													: "–"}
											</TableCell>
											<TableCell>
												{row.server && (
													<Sparkline
														values={onlineByServer.get(row.id)?.values ?? []}
														label={`${labelOf(row).name} players online over the range`}
													/>
												)}
											</TableCell>
											<TableCell className="text-right tabular-nums">
												{row.server ? tickCellText(row, locale) : "–"}
											</TableCell>
											<TableCell className="text-right tabular-nums">
												{row.server === undefined
													? "–"
													: row.tickMetric === undefined
														? "Needs the Paper plugin"
														: figure(row.msptValue, locale, 2)}
											</TableCell>
											<TableCell>
												{row.tickMetric !== undefined && (
													<Sparkline
														values={row.tickSeries}
														label={`${labelOf(row).name} tick rate over the range`}
													/>
												)}
											</TableCell>
											{canEditSettings && (
												<TableCell>
													{row.server && row.status !== "deleted" && (
														<Button
															variant="outline"
															size="sm"
															disabled={archiveMutation.isPending}
															onClick={(event) => {
																// The row opens its drawer; the button only changes archive state.
																event.stopPropagation()
																if (row.server) {
																	archiveMutation.mutate({
																		server: row.server,
																		archived: row.status !== "archived",
																	})
																}
															}}
														>
															{row.status === "archived"
																? "Restore"
																: "Archive"}
														</Button>
													)}
												</TableCell>
											)}
										</TableRow>
									</Fragment>
								))}
							</TableBody>
						</Table>
					</div>
					{archiveMutation.error && (
						<p role="alert" className="text-sm text-destructive">
							{errorMessage(archiveMutation.error)}
						</p>
					)}
				</GameQueryState>
			</section>

			<RowDrawer
				open={openRow !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setOpenServerId(null)
					}
				}}
				title={openRow ? labelOf(openRow).name : ""}
				details={openRow ? detailsOf(openRow, locale) : []}
				action={
					openRow?.server && openRow.status !== "deleted"
						? {
								label: "Open server",
								onSelect: () => onOpenServer(openRow.id),
							}
						: undefined
				}
			/>
		</div>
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
 * The tick figure of a row: its value for the software's gauge, or the plugin that provides it.
 *
 * @param row the server's row
 * @param locale the locale numbers are formatted in
 */
function tickCellText(row: ServerRow, locale: string): string {
	if (row.tickMetric === undefined) {
		return "Needs the Paper plugin"
	}
	return figure(row.tickValue, locale, 1)
}

/**
 * A figure in the number format, or a dash when the value is unknown.
 *
 * @param value the figure, null when unknown
 * @param locale the locale numbers are formatted in
 * @param decimals digits after the point
 */
function figure(
	value: number | null,
	locale: string,
	decimals: number
): string {
	return value === null ? "–" : formatValue(value, "number", decimals, locale)
}

/**
 * The previous period's values of one row, padded or cut to the current bucket count so they overlay
 * the current line by position. Empty when the previous period has not loaded.
 *
 * @param row the server's row
 * @param previousQueries the previous-period series, one per gauge in telemetry order
 * @param bucketCount the number of buckets in the current period
 */
function previousValuesOf(
	row: ServerRow,
	previousQueries: readonly { data: GameAnalyticsResponse | undefined }[],
	bucketCount: number
): (number | null)[] {
	const index = telemetryMetrics.indexOf(row.tickMetric ?? serverMetric.tps)
	const response = previousQueries[index]?.data
	const values = response ? (seriesByServer(response).get(row.id) ?? []) : []
	return Array.from(
		{ length: bucketCount },
		(_, bucket) => values[bucket] ?? null
	)
}

/**
 * The bucket width of a series, read from the spacing of its timestamps. Falls back to a minute
 * when the series has fewer than two buckets.
 *
 * @param timestamps bucket starts in epoch seconds
 */
function bucketSecondsOf(timestamps: readonly number[]): number {
	return timestamps.length > 1 ? timestamps[1] - timestamps[0] : 60
}

/**
 * The drawer's facts for one row. Unknown figures read as a dash, never zero.
 *
 * @param row the server's row
 * @param locale the locale dates are formatted in
 */
function detailsOf(row: ServerRow, locale: string): RowDetail[] {
	const server = row.server
	if (server === undefined) {
		return [
			{ label: "Backend name", value: row.name },
			{ label: "Status", value: serverStatusLabels[row.status] },
		]
	}
	return [
		{ label: "Server ID", value: row.id },
		{ label: "Software", value: softwareLabel(row.software) },
		{ label: "Status", value: serverStatusLabels[row.status] },
		{ label: "Proxy", value: proxyLinkText(row.proxyLink) },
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
			value: server.last_seen ? formatDateTime(server.last_seen, locale) : "–",
		},
		{
			label:
				row.tickMetric === serverMetric.regionTpsMin
					? "Lowest region TPS"
					: "TPS",
			value:
				row.tickMetric === undefined
					? "Needs the Paper plugin"
					: figure(row.tickValue, locale, 1),
		},
		{
			label: "MSPT",
			value:
				row.tickMetric === undefined
					? "Needs the Paper plugin"
					: figure(row.msptValue, locale, 2),
		},
	]
}
