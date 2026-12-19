import { Timestamp } from "@/components/timestamp"
import {
	useMutation,
	useQueries,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query"
import { Link, useParams } from "@tanstack/react-router"
import { cn } from "cn"
import { ChevronRight } from "lucide-react"
import { Fragment, useMemo, useState } from "react"
import { FilterChips } from "@/components/filter-chips"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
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
import { narrowRows } from "@/lib/game-values"
import {
	bucketSecondsOf,
	isPresenceStale,
	lowestTick,
} from "@/lib/network-stats"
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
} from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import { ServerComparison, type ComparisonSeries } from "./server-comparison"
import { serverRowLabel, setServerLabels } from "./server-labels"
import {
	figure,
	PageColumn,
	PanelGrid,
	TablePanel,
	panelTableClassName,
} from "./page-kit"

/** The metrics the page reads, in the order their queries are issued. */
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
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const refreshInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const [softwareChoice, setSoftwareChoice] = useState<string[]>([])
	const [statusChoice, setStatusChoice] = useState<string[]>([])

	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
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
	const onlineByServer = new Map<
		string,
		{ current: number | null; values: (number | null)[] }
	>()
	for (const series of serverOnlineQuery.data?.presence?.series ?? []) {
		const serverId = series.group?.server
		if (serverId !== undefined) {
			onlineByServer.set(serverId, {
				current: series.current,
				values: series.ccu,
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
	const nameCounts = new Map<string, number>()
	for (const row of rows) {
		const name = serverRowLabel(row).name
		nameCounts.set(name, (nameCounts.get(name) ?? 0) + 1)
	}
	const visibleRows = deletedLast(
		narrowRows(
			narrowRows(rowsInScope, (row) => row.software, softwareChoice),
			(row) => row.status,
			statusChoice
		)
	)
	// The Deleted group's header row spans every column of the table.
	const columnCount = canEditSettings ? 10 : 9

	const archiveMutation = useMutation({
		mutationFn: ({
			server,
			archived,
		}: {
			server: MinecraftServer
			archived: boolean
		}) => setMinecraftServerArchived(queryClient, projectId, server, archived),
	})

	const serverQueries = [activeServers, archivedServers]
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
			!rowsInScope.some((row) => row.id === serverId)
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
	const truncated = [...latestQueries, ...seriesQueries].some(
		(query) => query.data !== undefined && isTelemetryTruncated(query.data)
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
			current: null,
			peak: null,
			tick: row.tickValue,
		}))
	)
	const lowestRow = rows.find((row) => row.id === lowest?.serverId)
	const counted = rowsInScope.filter(
		(row) => row.status === "reporting" || row.status === "stale"
	)
	const onlineState = {
		pending: networkOnlineQuery.isPending || serverOnlineQuery.isPending,
		failed:
			networkOnlineQuery.error !== null || serverOnlineQuery.error !== null,
	}
	const busiest = rowsInScope
		.map((row) => ({
			row,
			online: onlineByServer.get(row.id)?.current ?? null,
		}))
		.filter((entry) => entry.online !== null)
		.sort((first, second) => (second.online ?? 0) - (first.online ?? 0))
		.at(0)
	const slowest = chartRows
		.filter((row) => row.msptValue !== null)
		.sort((first, second) => (second.msptValue ?? 0) - (first.msptValue ?? 0))
		.at(0)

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
					empty={servers.length === 0 && rows.length === 0}
					emptyMessage="No servers have registered with this project yet."
				>
					<Table className={panelTableClassName}>
						<TableHeader>
							<TableRow>
								<TableHead>Server</TableHead>
								<TableHead>Software</TableHead>
								<TableHead>Status</TableHead>
								<TableHead>Proxy</TableHead>
								<TableHead>Last seen</TableHead>
								<TableHead className="text-right">Online now</TableHead>
								<TableHead className="text-right">TPS</TableHead>
								<TableHead className="text-right">MSPT p95</TableHead>
								<TableHead className="w-0 text-right">
									<span className="sr-only">View</span>
								</TableHead>
								{canEditSettings && <TableHead />}
							</TableRow>
						</TableHeader>
						<TableBody>
							{visibleRows.map((row, index) => (
								<Fragment key={row.id}>
									{row.status === "deleted" &&
										visibleRows[index - 1]?.status !== "deleted" && (
											<TableRow>
												<TableCell
													colSpan={columnCount}
													className="text-xs font-medium text-muted-foreground"
												>
													Deleted
												</TableCell>
											</TableRow>
										)}
									<TableRow
										className={cn(opensOf(row) && "cursor-pointer")}
										onClick={() => {
											if (opensOf(row)) {
												onOpenServer(row.id)
											}
										}}
									>
										<TableCell>
											<div className="font-medium">
												{opensOf(row) ? (
													<Link
														className="underline-offset-4 hover:underline"
														to="/$orgSlug/$projectSlug/servers/$serverId"
														params={{
															orgSlug,
															projectSlug,
															serverId: row.id,
														}}
														onClick={(event) => event.stopPropagation()}
													>
														{serverRowLabel(row).name}
													</Link>
												) : (
													serverRowLabel(row).name
												)}
											</div>
											{(nameCounts.get(serverRowLabel(row).name) ?? 0) > 1 && (
												<div className="text-xs text-muted-foreground">
													{row.id.slice(-8)}
												</div>
											)}
										</TableCell>
										<TableCell>{softwareLabel(row.software)}</TableCell>
										<TableCell>{serverStatusLabels[row.status]}</TableCell>
										<TableCell>{proxyLinkText(row.proxyLink)}</TableCell>
										<TableCell className="whitespace-nowrap">
											{row.server.last_seen ? (
												<Timestamp value={row.server.last_seen} />
											) : (
												"–"
											)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(
												onlineByServer.get(row.id)?.current ?? null,
												"number",
												0,
												locale
											)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{tickCellText(row, locale)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{row.tickMetric === undefined
												? "–"
												: figure(row.msptValue, "number", 1, locale)}
										</TableCell>
										<TableCell className="w-0 text-right whitespace-nowrap">
											{opensOf(row) ? (
												<Link
													className="inline-flex items-center gap-0.5 text-sm font-medium text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
													to="/$orgSlug/$projectSlug/servers/$serverId"
													params={{
														orgSlug,
														projectSlug,
														serverId: row.id,
													}}
													onClick={(event) => event.stopPropagation()}
													aria-label={`View ${serverRowLabel(row).name}`}
												>
													View
													<ChevronRight className="size-4" aria-hidden="true" />
												</Link>
											) : (
												"–"
											)}
										</TableCell>
										{canEditSettings && (
											<TableCell className="w-0 text-right">
												{row.status !== "deleted" && (
													<Button
														variant="outline"
														size="sm"
														disabled={archiveMutation.isPending}
														onClick={(event) => {
															// The row opens its drawer; the button only changes archive state.
															event.stopPropagation()
															archiveMutation.mutate({
																server: row.server,
																archived: row.status !== "archived",
															})
														}}
													>
														{row.status === "archived" ? "Restore" : "Archive"}
													</Button>
												)}
											</TableCell>
										)}
									</TableRow>
								</Fragment>
							))}
						</TableBody>
					</Table>
					{archiveMutation.error && (
						<p role="alert" className="px-4 py-3 text-sm text-destructive">
							{errorMessage(archiveMutation.error)}
						</p>
					)}
				</GameQueryState>
			</TablePanel>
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
						value: onlineState.failed
							? "–"
							: figure(busiest?.online ?? null, "number", 0, locale),
						detail: onlineStale ? (
							<>
								No data since <Timestamp value={onlinePin.asOf} />
							</>
						) : busiest === undefined ? undefined : (
							serverRowLabel(busiest.row).name
						),
						warn: onlineStale,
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
						label: "Highest MSPT p95",
						pending: latestQueries.some((query) => query.isPending),
						value: figure(slowest?.msptValue ?? null, "number", 1, locale),
						detail:
							slowest === undefined ? undefined : serverRowLabel(slowest).name,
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
				onRetry={() => void serverOnlineQuery.refetch()}
				emptyMessage="No players online in this range."
			/>
			{showsTicks && (
				<PanelGrid columns={2}>
					<ServerComparison
						title="TPS"
						yAxis={{ min: 0 }}
						series={tickSeries}
						timestamps={comparisonTimestamps}
						bucketSeconds={bucketSecondsOf(
							comparisonTimestamps,
							chartFrom,
							chartTo
						)}
						from={chartFrom}
						to={chartTo}
						compare={compare}
						decimals={1}
						locale={locale}
						{...telemetryState(
							telemetryMetrics.indexOf(
								chartRows[0]?.tickMetric ?? serverMetric.tps
							)
						)}
						emptyMessage="No TPS data in this range."
						notices={tickNotices}
					/>
					<ServerComparison
						title="MSPT p95"
						yAxis={{ min: 0 }}
						series={msptSeries}
						timestamps={comparisonTimestamps}
						bucketSeconds={bucketSecondsOf(
							comparisonTimestamps,
							chartFrom,
							chartTo
						)}
						from={chartFrom}
						to={chartTo}
						compare={compare}
						decimals={1}
						locale={locale}
						{...telemetryState(msptIndex)}
						emptyMessage="No MSPT data in this range."
					/>
				</PanelGrid>
			)}
		</PageColumn>
	)
}

/**
 * Whether a row opens its server's page: a registered server that has not been deleted.
 *
 * @param row the server's row
 */
function opensOf(row: ServerRow): boolean {
	return row.status !== "deleted"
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
 * The tick figure of a row: its value for the software's gauge, or a dash for a proxy, which has no ticks.
 *
 * @param row the server's row
 * @param locale the locale numbers are formatted in
 */
function tickCellText(row: ServerRow, locale: string): string {
	if (row.tickMetric === undefined) {
		return "–"
	}
	return figure(row.tickValue, "number", 1, locale)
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
