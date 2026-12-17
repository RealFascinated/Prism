import { queryOptions } from "@tanstack/react-query"
import { type TimeRange, resolveTimeRange } from "../time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "./game-analytics"
import { queryKeys } from "./keys"
import { isDeletedServer } from "./server-deletion"
import type { MinecraftServer } from "./servers"

/** Two missed registrations, five minutes apart, make a server stale. */
export const serverStaleMilliseconds = 10 * 60 * 1000

/** The server gauges the Minecraft pack declares; a server only reports the ones its software has. */
export const serverMetric = {
	tps: "minecraft.tps",
	regionTpsMin: "minecraft.region_tps_min",
	mspt: "minecraft.mspt",
} as const

export type ServerMetric = (typeof serverMetric)[keyof typeof serverMetric]

/** `latest` is one value per server for a range; `series` is a value per bucket per server. */
export type ServerTelemetryShape = "latest" | "series"

/** `unlinked` is a proxy backend the proxy reports that no registered server is linked to. */
export type ServerStatus =
	"reporting" | "stale" | "archived" | "deleted" | "unlinked"

/** The proxy a registered server is linked to, and the name the proxy knows that backend by. */
export type ProxyLink = {
	proxyName: string
	backendName: string | null
}

/**
 * One row on the Servers page: a registered server or an unlinked proxy backend. Every telemetry figure is
 * null when unknown, never zero.
 */
export type ServerRow = {
	id: string
	/** The registered server, or undefined for an unlinked proxy backend. */
	server: MinecraftServer | undefined
	name: string
	software: string
	status: ServerStatus
	/** The proxy this server is linked to, or null when it is not linked to one. */
	proxyLink: ProxyLink | null
	/** The gauge that shows this server's tick rate, or undefined when its software reports none. */
	tickMetric: ServerMetric | undefined
	tickValue: number | null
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
 * The request for one server gauge, grouped by server over the instants it reads. The `latest` shape
 * gives each server's last value; `series` gives per-server buckets. Nothing is combined across servers.
 *
 * @param metric the gauge to read
 * @param instants the start and end the query covers
 * @param shape the table of latest values or the per-bucket series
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
	// A table (one row per server) needs `metrics`; a bare `aggregation` without `interval` returns a series instead.
	return shape === "latest"
		? { ...scope, metrics: [{ key: "value", aggregation: "latest" }] }
		: { ...scope, aggregation: "avg", interval: "auto" }
}

/**
 * The query for one server gauge over a range. The range is resolved when the query runs, so a
 * refresh reads the newest data; the key holds the range text, so a project, range or shape change
 * never serves another's results.
 *
 * @param projectId the project from the route
 * @param metric the gauge to read
 * @param range the page range, relative or absolute
 * @param shape the latest table or the series
 */
export function serverTelemetryQuery(
	projectId: string,
	metric: ServerMetric,
	range: TimeRange,
	shape: ServerTelemetryShape
) {
	return queryOptions({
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

/** A finite number, or null when the answer holds no usable value for the bucket or server. */
function finiteOrNull(value: unknown): number | null {
	return typeof value === "number" && Number.isFinite(value) ? value : null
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
			latest.set(serverId, finiteOrNull(value))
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
			byServer.set(serverId, series.values.map(finiteOrNull))
		}
	}
	return byServer
}

/**
 * Whether the answer left some servers out because the query hit its group cap. The page says so
 * instead of showing those servers as having no telemetry.
 *
 * @param response a telemetry answer
 */
export function isTelemetryTruncated(response: GameAnalyticsResponse): boolean {
	return response.truncated === true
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
	const lastSeenMilliseconds = server.last_seen
		? Date.parse(server.last_seen)
		: Number.NaN
	if (
		!Number.isFinite(lastSeenMilliseconds) ||
		nowMilliseconds - lastSeenMilliseconds > serverStaleMilliseconds
	) {
		return "stale"
	}
	return "reporting"
}

/** The gauge answers the rows read, one map per metric; a missing map means its query has not answered. */
export type ServerTelemetry = {
	latest: Partial<Record<ServerMetric, Map<string, number | null>>>
	series: Partial<Record<ServerMetric, Map<string, (number | null)[]>>>
}

/**
 * The proxy link of a registered server. The proxy's name comes from the project's servers when that proxy is
 * registered, and falls back to its ID otherwise.
 *
 * @param server the registered server
 * @param servers the project's active and archived servers, to find the proxy's name
 */
export function proxyLinkOf(
	server: MinecraftServer,
	servers: readonly MinecraftServer[]
): ProxyLink | null {
	if (!server.proxy_id) {
		return null
	}
	const proxy = servers.find((candidate) => candidate.id === server.proxy_id)
	return {
		proxyName: proxy?.name ?? server.proxy_id,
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
	return servers.flatMap((server) => {
		if (!server.id) {
			return []
		}
		const tickMetric = tickMetricOf(server.software)
		const row: ServerRow = {
			id: server.id,
			server,
			name: server.name ?? server.id,
			software: server.software ?? "",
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
		return [row]
	})
}

/**
 * One row per unlinked proxy backend. A backend has no registration, so it has no software, no status
 * clock and no telemetry: its figures stay unknown.
 *
 * @param backendNames the backend names the proxy reported that no server links to
 */
export function buildUnlinkedRows(
	backendNames: readonly string[]
): ServerRow[] {
	return backendNames.map((backendName) => ({
		id: `unlinked:${backendName}`,
		server: undefined,
		name: backendName,
		software: "",
		status: "unlinked",
		proxyLink: null,
		tickMetric: undefined,
		tickValue: null,
		msptValue: null,
		tickSeries: [],
	}))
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
function isProxySoftware(software: string | undefined): boolean {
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

/** Labels of the status values the chips show. */
export const serverStatusLabels: Record<ServerStatus, string> = {
	reporting: "Reporting",
	stale: "Stale",
	archived: "Archived",
	deleted: "Deleted",
	unlinked: "Unlinked",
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

/** How a metric is reduced over the range: its last value, its mean, or its highest. */
export type ServerAggregation = "latest" | "avg" | "max"

/** A query without its range: the page resolves the range when the query runs. */
export type ServerQueryTemplate = Omit<GameAnalyticsRequest, "from" | "to">

/**
 * The gauge table of one server: one row per group, so its value reads as a table rather than a
 * series. The server filter is part of every gauge read, so a server's
 * figures never include another server's values.
 *
 * @param serverId the server the page is scoped to
 * @param metric the metric name from the pack
 * @param aggregation the reduction over the range
 * @param groupBy label keys to split the answer by, such as `world`; empty for one value
 */
export function serverGaugeTemplate(
	serverId: string,
	metric: string,
	aggregation: ServerAggregation,
	groupBy: readonly string[]
): ServerQueryTemplate {
	return {
		source: "metrics",
		metric,
		metrics: [{ key: "value", aggregation }],
		filters: [{ property: "server", op: "eq", value: serverId }],
		...(groupBy.length === 0 ? {} : { group_by: [...groupBy] }),
	}
}

/**
 * The gauge of one server as an average per bucket over the range, for its chart.
 *
 * @param serverId the server the page is scoped to
 * @param metric the metric name from the pack
 */
export function serverGaugeSeriesTemplate(
	serverId: string,
	metric: string
): ServerQueryTemplate {
	return {
		source: "metrics",
		metric,
		aggregation: "avg",
		interval: "auto",
		filters: [{ property: "server", op: "eq", value: serverId }],
	}
}

/**
 * The event count of one server, split by the given event properties. The server is the reporting
 * plugin's ID, so the filter keeps only that server's visits.
 *
 * @param serverId the server the page is scoped to
 * @param eventName the event name from the pack
 * @param groupBy event properties to split the count by; empty for one total
 */
export function serverEventTemplate(
	serverId: string,
	eventName: string,
	groupBy: readonly string[]
): ServerQueryTemplate {
	return {
		source: "events",
		event_name: eventName,
		metrics: [{ key: "value", aggregation: "count" }],
		filters: [{ property: "server", op: "eq", value: serverId }],
		...(groupBy.length === 0 ? {} : { group_by: [...groupBy] }),
	}
}

/**
 * The query of a template over a range. The key holds the project, the template and the range text,
 * so a project, server or range change never serves another's results.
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
export function tableRows(
	response: GameAnalyticsResponse
): { keys: unknown[]; value: number | null }[] {
	return (response.rows ?? []).map((row) => ({
		keys: row.slice(0, -1),
		value: finiteOrNull(row[row.length - 1]),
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
 * The online gauge a server's own telemetry reads: a proxy reports its proxy count, a backend its
 * player count.
 *
 * @param software the software the server registered with
 */
export function onlineGaugeOf(software: string | undefined): string {
	return isProxySoftware(software) ? serverGauge.proxyOnline : serverGauge.online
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
 * The proxy column text of a server: its proxy, with the name the proxy knows the backend by when it
 * differs, or a dash when the server is not linked to a proxy.
 *
 * @param link the server's proxy link, or null when it has none
 */
export function proxyLinkText(link: ProxyLink | null): string {
	if (link === null) {
		return "–"
	}
	return link.backendName === null
		? link.proxyName
		: `${link.proxyName} (${link.backendName})`
}
