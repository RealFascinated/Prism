import { gamePlaceholder } from "@/lib/queries/games/game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import { type TimeRange, resolveTimeRange } from "@/lib/format/time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "@/lib/queries/games/game-analytics"
import { queryKeys } from "@/lib/queries/keys"
import { isDeletedServer } from "@/lib/queries/servers/server-deletion"
import type { MinecraftServer } from "@/lib/queries/servers/servers"
import { numberOrNull } from "@/lib/format/numbers"

/** Two missed registrations, five minutes apart, make a server stale. */
export const serverStaleMilliseconds = 10 * 60 * 1000

/**
 * The server metrics the Minecraft pack reports: tick rate gauges and the MSPT histogram of every tick's
 * duration. A server only reports the ones its software has.
 */
export const serverMetric = {
	tps: "minecraft.tps",
	regionTpsMin: "minecraft.region_tps_min",
	mspt: "minecraft.mspt",
} as const

export type ServerMetric = (typeof serverMetric)[keyof typeof serverMetric]

/** `latest` is one value per server for a range; `series` is a value per bucket per server. */
export type ServerTelemetryShape = "latest" | "series"

export const telemetryMetrics: ServerMetric[] = [
	serverMetric.tps,
	serverMetric.regionTpsMin,
	serverMetric.mspt,
]

function onlineCountsByServer(answer: GameAnalyticsResponse | undefined) {
	const counts = new Map<string, number | null>()
	for (const series of answer?.presence?.series ?? []) {
		const serverId = series.group?.server
		if (serverId !== undefined) {
			counts.set(serverId, series.current)
		}
	}
	return counts
}

export type ServerStatus = "reporting" | "stale" | "archived" | "deleted"

/**
 * The proxy link of a registered server. A linked backend names a registered proxy and the backend name the
 * proxy routes it under; an unresolved link names a proxy ID the project's servers do not include, so the
 * interface says the proxy is unknown instead of showing the raw ID; an unlinked server has no proxy link; a proxy
 * itself routes no backend, so it has no proxy link to show.
 */
export type ProxyLink =
	| { kind: "linked"; proxyName: string; backendName: string | null }
	| { kind: "unknown"; backendName: string | null }
	| { kind: "unlinked" }
	| { kind: "notApplicable" }

/**
 * One row on the Servers page: a registered server. Every telemetry figure is null when unknown, never zero.
 */
export type ServerRow = {
	id: string
	server: MinecraftServer
	name: string
	software: string
	status: ServerStatus
	/** The proxy this server is linked to, or the unlinked state when it has none. */
	proxyLink: ProxyLink
	/** The gauge that shows this server's tick rate, or undefined when its software reports none. */
	tickMetric: ServerMetric | undefined
	tickValue: number | null
	/** The server's average MSPT over the range, or null when it reports no ticks. */
	msptValue: number | null
	tickSeries: (number | null)[]
}

/**
 * The gauge a server's tick rate comes from. Folia has no global TPS, only the lowest region TPS;
 * a proxy has no ticks or worlds, so it has no backend telemetry at all.
 *
 * @param software the software the server registered with
 */
export function tickMetricOf(
	software: string | undefined
): ServerMetric | undefined {
	if (software === "paper") {
		return serverMetric.tps
	}
	if (software === "folia") {
		return serverMetric.regionTpsMin
	}
	return undefined
}

/**
 * How a server metric is reduced for a table or a series. Tick gauges give their last value in a
 * table and their average per bucket; the MSPT histogram gives its average in both.
 *
 * @param metric the metric to reduce
 * @param shape the latest table or the series
 */
function telemetryAggregationOf(
	metric: ServerMetric,
	shape: ServerTelemetryShape
): ServerAggregation {
	if (metric === serverMetric.mspt) {
		return "avg"
	}
	return shape === "latest" ? "latest" : "avg"
}

/**
 * The request for one server metric, grouped by server over the instants it reads. The `latest` shape
 * gives each server's table value; `series` gives per-server buckets. Nothing is combined across servers.
 *
 * @param metric the metric to read
 * @param instants the start and end the query covers
 * @param shape the table of values or the per-bucket series
 */
export function serverTelemetryRequest(
	metric: ServerMetric,
	instants: { from: Date; to: Date },
	shape: ServerTelemetryShape
): GameAnalyticsRequest {
	const scope = {
		source: "metrics" as const,
		metric,
		group_by: ["server"],
		from: instants.from.toISOString(),
		to: instants.to.toISOString(),
	}
	const aggregation = telemetryAggregationOf(metric, shape)
	// A table (one row per server) needs `metrics`; a bare `aggregation` with `interval` returns a series instead.
	return shape === "latest"
		? { ...scope, metrics: [{ key: "value", aggregation }] }
		: { ...scope, aggregation, interval: "auto" }
}

/**
 * The query for one server metric over a range. The range is resolved when the query runs, so a
 * refresh reads the newest data.
 *
 * @param projectId the project from the route
 * @param metric the metric to read
 * @param range the page range, relative or absolute
 * @param shape the table of values or the series
 */
export function serverTelemetryQuery(
	projectId: string,
	metric: ServerMetric,
	range: TimeRange,
	shape: ServerTelemetryShape
) {
	return queryOptions({
		...gamePlaceholder(projectId, metric, shape),
		queryKey: queryKeys.gameAnalytics(projectId, {
			view: "servers",
			metric,
			range,
			shape,
		}),
		queryFn: ({ signal }) =>
			fetchGameAnalytics(
				projectId,
				serverTelemetryRequest(metric, resolveAt(range, new Date()), shape),
				signal
			),
	})
}

/**
 * Resolves a range to the instants a query reads.
 *
 * @param range the page range
 * @param now the time the range's relative ends count from
 * @throws Error when the range cannot be read
 */
export function resolveAt(
	range: TimeRange,
	now: Date
): { from: Date; to: Date } {
	const resolved = resolveTimeRange(range, now)
	if (!resolved) {
		throw new Error("Invalid time range")
	}
	return resolved
}

/**
 * The latest value of each server in a table answer, keyed by server ID. A server the answer
 * leaves out is absent from the map, so callers show it as unknown.
 *
 * @param response the answer to a `latest` request
 */
export function latestByServer(
	response: GameAnalyticsResponse
): Map<string, number | null> {
	const latest = new Map<string, number | null>()
	for (const row of response.rows ?? []) {
		const [serverId, value] = row
		if (typeof serverId === "string") {
			latest.set(serverId, numberOrNull(value))
		}
	}
	return latest
}

/**
 * The per-bucket values of each server in a series answer, keyed by server ID. Values line up with
 * the answer's timestamps.
 *
 * @param response the answer to a `series` request
 */
export function seriesByServer(
	response: GameAnalyticsResponse
): Map<string, (number | null)[]> {
	const byServer = new Map<string, (number | null)[]>()
	for (const series of response.series ?? []) {
		// The schema types every group key as present; a series from a query without `server` has none.
		const serverId = series.group.server as string | undefined
		if (serverId !== undefined) {
			byServer.set(serverId, series.values.map(numberOrNull))
		}
	}
	return byServer
}

/**
 * Where a server stands at a time. An archived server is archived whatever it last sent; a server
 * that has not registered within the stale window, or never has, is stale.
 *
 * @param server the registered server
 * @param nowMilliseconds the time the page reads the status at, epoch milliseconds
 */
export function serverStatus(
	server: MinecraftServer,
	nowMilliseconds: number
): ServerStatus {
	if (isDeletedServer(server)) {
		return "deleted"
	}
	if (server.archived_at) {
		return "archived"
	}
	const lastSeenMilliseconds = Date.parse(server.last_seen)
	if (
		!Number.isFinite(lastSeenMilliseconds) ||
		nowMilliseconds - lastSeenMilliseconds > serverStaleMilliseconds
	) {
		return "stale"
	}
	return "reporting"
}

/** The telemetry answers the rows read, one map per metric; a missing map means its query has not answered. */
export type ServerTelemetry = {
	latest: Partial<Record<ServerMetric, Map<string, number | null>>>
	series: Partial<Record<ServerMetric, Map<string, (number | null)[]>>>
}

/**
 * The proxy link of a registered server. The proxy's name comes from the project's servers when that proxy is
 * registered; a link whose proxy is not among the project's servers stays explicitly unknown rather than showing
 * its raw ID. A proxy server is never linked to a proxy, so it is not applicable.
 *
 * @param server the registered server
 * @param servers the project's active and archived servers, to find the proxy's name
 */
export function proxyLinkOf(
	server: MinecraftServer,
	servers: readonly MinecraftServer[]
): ProxyLink {
	if (isProxySoftware(server.software)) {
		return { kind: "notApplicable" }
	}
	if (!server.proxy_id) {
		return { kind: "unlinked" }
	}
	const proxy = servers.find((candidate) => candidate.id === server.proxy_id)
	if (!proxy) {
		return { kind: "unknown", backendName: server.proxy_backend ?? null }
	}
	return {
		kind: "linked",
		proxyName: proxy.name,
		backendName: server.proxy_backend ?? null,
	}
}

/**
 * One row per registered server, archived servers included. Each row reads its own tick gauge and
 * never a figure summed or averaged across servers.
 *
 * @param servers the project's active and archived servers
 * @param nowMilliseconds the time the status is read at, epoch milliseconds
 * @param telemetry the answers for the page range, grouped by server
 */
export function buildServerRows(
	servers: readonly MinecraftServer[],
	nowMilliseconds: number,
	telemetry: ServerTelemetry
): ServerRow[] {
	return servers.map((server) => {
		const tickMetric = tickMetricOf(server.software)
		const row: ServerRow = {
			id: server.id,
			server,
			name: server.name,
			software: server.software,
			status: serverStatus(server, nowMilliseconds),
			proxyLink: proxyLinkOf(server, servers),
			tickMetric,
			tickValue: tickMetric
				? (telemetry.latest[tickMetric]?.get(server.id) ?? null)
				: null,
			msptValue: tickMetric
				? (telemetry.latest[serverMetric.mspt]?.get(server.id) ?? null)
				: null,
			tickSeries: tickMetric
				? (telemetry.series[tickMetric]?.get(server.id) ?? [])
				: [],
		}
		return row
	})
}

/**
 * The rows that describe one server, for the page's server scope. Nothing scoped keeps every row.
 *
 * @param rows the page's rows
 * @param serverId the server the URL scopes the page to, if any
 */
export function scopeRowsToServer(
	rows: readonly ServerRow[],
	serverId: string | undefined
): ServerRow[] {
	return serverId === undefined
		? [...rows]
		: rows.filter((row) => row.id === serverId)
}

/** Labels of the software values the chips show; other values show as registered. */
const softwareLabels: Record<string, string> = {
	paper: "Paper",
	folia: "Folia",
	velocity: "Velocity",
	bungeecord: "BungeeCord",
}

/** The software values that are proxies; a proxy has no ticks and reports network joins. */
const proxySoftware = new Set(["velocity", "bungeecord"])

/**
 * Whether a software value is a proxy.
 *
 * @param software the software the server registered with
 */
export function isProxySoftware(software: string | undefined): boolean {
	return software !== undefined && proxySoftware.has(software)
}

/**
 * The label of a software value.
 *
 * @param software the registered software
 */
export function softwareLabel(software: string): string {
	return softwareLabels[software] ?? software
}

export const serverStatusLabels: Record<ServerStatus, string> = {
	reporting: "Reporting",
	stale: "Stale",
	archived: "Archived",
	deleted: "Deleted",
}

/**
 * The filter chip options for one field of the rows, each with the count of rows it matches.
 *
 * @param rows the page's rows, before any chip narrows them
 * @param valueOf the field a chip filters on
 * @param labelOf the text a chip shows for a value
 */
export function countOptions<TValue extends string>(
	rows: readonly ServerRow[],
	valueOf: (row: ServerRow) => TValue,
	labelOf: (value: TValue) => string
): { value: TValue; label: string; count: number }[] {
	const counts = new Map<TValue, number>()
	for (const row of rows) {
		const value = valueOf(row)
		counts.set(value, (counts.get(value) ?? 0) + 1)
	}
	return [...counts.entries()].map(([value, count]) => ({
		value,
		label: labelOf(value),
		count,
	}))
}

/** The gauges and counters the server detail page reads, by their pack names. */
export const serverGauge = {
	online: "minecraft.online",
	proxyOnline: "minecraft.proxy_online",
	heapUsedBytes: "minecraft.heap_used_bytes",
	loadedChunks: "minecraft.loaded_chunks",
	entities: "minecraft.entities",
	worldChunks: "minecraft.world_chunks",
	worldEntities: "minecraft.world_entities",
	worldSizeBytes: "minecraft.world_size_bytes",
	mobs: "minecraft.mobs",
} as const

/** The event the proxy sends on every heartbeat; only a Prism proxy plugin reports it. */
export const proxyHeartbeatEvent = "network.heartbeat"

/** How a metric is reduced over the range: its last value, its mean, its highest, or a percentile of a histogram. */
export type ServerAggregation =
	"latest" | "avg" | "min" | "max" | "p50" | "p90" | "p95"

/** A query without its range: the page resolves the range when the query runs. */
export type ServerQueryTemplate = Omit<GameAnalyticsRequest, "from" | "to">

/**
 * The metric of one server per bucket over the range, for its chart.
 *
 * @param serverId the server the page is scoped to
 * @param metric the metric name from the pack
 * @param aggregation the reduction each bucket takes
 * @param groupBy the label to split into separate lines, omitted for server totals
 */
export function serverGaugeSeriesTemplate(
	serverId: string,
	metric: string,
	aggregation: ServerAggregation,
	groupBy?: "world" | "type"
): ServerQueryTemplate {
	return {
		source: "metrics",
		metric,
		aggregation,
		interval: "auto",
		...(groupBy ? { group_by: [groupBy] } : {}),
		filters: [{ property: "server", op: "eq", value: serverId }],
	}
}

export function proxyOnlineSeriesQuery(
	projectId: string,
	serverId: string,
	range: TimeRange
) {
	return serverAnalyticsQuery(
		projectId,
		serverGaugeSeriesTemplate(serverId, serverGauge.proxyOnline, "max"),
		range
	)
}

/** A proxy that has let this many of its own report intervals pass has stopped reporting. */
const missedReportsBeforeStale = 3

/** The longest report interval the plugin can be set to, assumed until a proxy has reported twice. */
const longestReportSeconds = 5 * 60

/**
 * The online count of each proxy that is still reporting. A proxy's report interval is configurable, so it is
 * read from the median gap between its own recent reports; a proxy that has stopped is left out rather than
 * keeping its last count.
 *
 * @param response the per-server series of recent reports, one bucket per minute
 */
export function currentProxyCounts(
	response: GameAnalyticsResponse
): Map<string, number> {
	const now = Date.parse(response.to) / 1000
	const counts = new Map<string, number>()
	for (const [serverId, values] of seriesByServer(response)) {
		const reports = values.flatMap((count, index) =>
			count === null ? [] : [{ count, at: response.timestamps?.[index] ?? 0 }]
		)
		const last = reports.at(-1)
		const gaps = reports
			.slice(1)
			.map((report, index) => report.at - reports[index].at)
			.sort((first, second) => first - second)
		const interval = gaps[Math.floor(gaps.length / 2)] ?? longestReportSeconds
		if (last && now - last.at <= missedReportsBeforeStale * interval) {
			counts.set(serverId, last.count)
		}
	}
	return counts
}

/**
 * The current online count of each proxy. The window holds several reports even at the longest interval.
 *
 * @param projectId the project from the route
 * @param serverId the one proxy to read, or every proxy when omitted
 */
export function proxyOnlineNowQuery(projectId: string, serverId?: string) {
	return queryOptions({
		...serverAnalyticsQuery(
			projectId,
			{
				source: "metrics",
				metric: serverGauge.proxyOnline,
				aggregation: "latest",
				interval: "1m",
				group_by: ["server"],
				...(serverId === undefined
					? {}
					: { filters: [{ property: "server", op: "eq", value: serverId }] }),
			},
			{ from: "now-30m", to: "now" }
		),
		select: currentProxyCounts,
	})
}

export function proxyOnlineComparisonQuery(
	projectId: string,
	range: TimeRange
) {
	return serverAnalyticsQuery(
		projectId,
		{
			source: "metrics",
			metric: serverGauge.proxyOnline,
			aggregation: "max",
			interval: "auto",
			group_by: ["server"],
		},
		range
	)
}

/**
 * The current online count of each server: proxies from their own reports, backends from the presence answer.
 * A presence answer lists only servers that had players, so a backend it leaves out has none online, unless
 * the answer is unavailable or was cut short.
 *
 * @param servers the registered servers
 * @param presence the presence series grouped by server, once loaded
 * @param proxyCounts the count of each proxy that is still reporting, once loaded
 * @returns counts by server id; a null or missing count is unknown
 */
export function serverOnlineCounts(
	servers: readonly MinecraftServer[],
	presence: GameAnalyticsResponse | undefined,
	proxyCounts: ReadonlyMap<string, number> | undefined
) {
	const counts = onlineCountsByServer(presence)
	const complete =
		presence?.presence?.status === "ok" && presence.presence.truncated !== true
	for (const server of servers) {
		if (isProxySoftware(server.software)) {
			counts.set(server.id, proxyCounts?.get(server.id) ?? null)
		} else if (complete && !counts.has(server.id)) {
			counts.set(server.id, 0)
		}
	}
	return counts
}

export type ServerVisitEvent = "player.quit" | "player.death"

export function dailyServerEventTemplate(
	serverId: string,
	eventName: ServerVisitEvent
): ServerQueryTemplate {
	return {
		source: "events",
		event_name: eventName,
		metrics: [{ key: "value", aggregation: "count" }],
		interval: "1d",
		filters: [{ property: "server", op: "eq", value: serverId }],
		group_by: eventName === "player.quit" ? ["reason"] : ["damage_type"],
	}
}

/**
 * The query of a template over a range. Relative ranges resolve on each refresh.
 *
 * @param projectId the project from the route
 * @param template the request without its range
 * @param range the page range, relative or absolute
 */
export function serverAnalyticsQuery(
	projectId: string,
	template: ServerQueryTemplate,
	range: TimeRange
) {
	return queryOptions({
		...gamePlaceholder(projectId, template),
		queryKey: queryKeys.gameAnalytics(projectId, {
			view: "server",
			template,
			range,
		}),
		queryFn: ({ signal }) => {
			const instants = resolveAt(range, new Date())
			return fetchGameAnalytics(
				projectId,
				{
					...template,
					from: instants.from.toISOString(),
					to: instants.to.toISOString(),
				},
				signal
			)
		},
	})
}

/**
 * The rows of a table answer as their group keys and value. The value is the last cell of each row,
 * so a row with a missing or non-finite value reads as null, never zero.
 *
 * @param response a table answer
 */
function tableRows(
	response: GameAnalyticsResponse
): { keys: unknown[]; value: number | null }[] {
	return (response.rows ?? []).map((row) => ({
		keys: row.slice(0, -1),
		value: numberOrNull(row[row.length - 1]),
	}))
}

/**
 * The value of a whole-range table with no group keys, or null when the answer has no row.
 *
 * @param response a table answer without `group_by`
 */
export function singleValue(response: GameAnalyticsResponse): number | null {
	return tableRows(response)[0]?.value ?? null
}

/**
 * The per-server reports of a proxy-free window: whether the range's sessions come only from backend
 * plugins and more than one server reported. Proxy sessions are authoritative network-wide, so any
 * proxy heartbeat in the range hides the notice, and an unknown count hides it too.
 *
 * @param proxyHeartbeatCount heartbeats the proxy sent in the range, or null while unknown
 * @param reportingCount backend servers that reported in the range, or null while unknown
 */
export function showsVisitNotice(
	proxyHeartbeatCount: number | null,
	reportingCount: number | null
): boolean {
	return (
		proxyHeartbeatCount === 0 && reportingCount !== null && reportingCount > 1
	)
}

/**
 * The number of servers that reported a positive value in a per-server table, such as the highest
 * online count of each server over the range.
 *
 * @param response a table answer grouped by server
 */
export function reportingServerCount(response: GameAnalyticsResponse): number {
	return tableRows(response).filter((row) => (row.value ?? 0) > 0).length
}

/**
 * Whether a server's own telemetry exists at all: only the Paper plugin (Paper or Folia) reports
 * backend gauges, so a proxy or any other software shows them as unavailable.
 *
 * @param software the software the server registered with
 */
export function hasBackendTelemetry(software: string | undefined): boolean {
	return tickMetricOf(software) !== undefined
}

/**
 * The proxy column text of a server: its proxy, with the backend name the proxy routes it under, or an explicit
 * unlinked or unknown label. A raw proxy ID is never shown. A proxy itself shows a dash, since "not linked" would
 * suggest it is missing a proxy.
 *
 * @param link the server's proxy link
 */
export function proxyLinkText(link: ProxyLink): string {
	if (link.kind === "notApplicable") {
		return "–"
	}
	if (link.kind === "unlinked") {
		return "Not linked"
	}
	const name = link.kind === "linked" ? link.proxyName : "Unknown proxy"
	return link.backendName === null ? name : `${name} (${link.backendName})`
}
