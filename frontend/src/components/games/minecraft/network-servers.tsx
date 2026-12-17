import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import { PlayerCard, figure } from "./player-activity"
import { presenceStateProps } from "./network-stats"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { lowestTick, type ServerFigures } from "@/lib/network-stats"
import { presenceQuery, type PresencePin } from "@/lib/queries/network"
import { playerScope } from "@/lib/queries/players"
import {
	isTelemetryTruncated,
	latestByServer,
	serverMetric,
	serverTelemetryQuery,
	tickMetricOf,
} from "@/lib/queries/server-analytics"
import {
	minecraftServersQuery,
	type MinecraftServer,
} from "@/lib/queries/servers"
import type { TimeRange } from "@/lib/time-range"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"

/** The props of the Servers card: the page's pin, range and server selection. */
export type NetworkServersProps = {
	projectId: string
	pin: PresencePin
	range: TimeRange
	/** The server the page is filtered to, which the table marks. */
	serverId: string | undefined
	onSelectServer: (serverId: string) => void
	refetchInterval: number | false
	locale: string
}

/** One row of the Servers table: a registered server and its per-server figures. */
type ServerTableRow = ServerFigures & {
	name: string
	/** Whether the server reports a tick rate, so its TPS can be shown at all. */
	hasTicks: boolean
	mspt: number | null
}

/**
 * The table rows: every registered server with its online figures and the telemetry its software
 * reports. A server without a tick gauge shows no TPS rather than a zero.
 *
 * @param servers the project's active servers, in the order to show them
 * @param currentByServer the series' current count per server
 * @param peakByServer the series' peak per server
 * @param tickByServer the latest tick value per server, from the software's tick gauge
 * @param msptByServer the latest milliseconds-per-tick per server
 */
export function serverTableRows(
	servers: readonly MinecraftServer[],
	currentByServer: ReadonlyMap<string, number | null>,
	peakByServer: ReadonlyMap<string, number | null>,
	tickByServer: ReadonlyMap<string, number | null>,
	msptByServer: ReadonlyMap<string, number | null>
): ServerTableRow[] {
	return servers.flatMap((server) => {
		if (server.id === undefined) {
			return []
		}
		const hasTicks = tickMetricOf(server.software) !== undefined
		return [
			{
				serverId: server.id,
				name: server.name ?? server.id,
				current: currentByServer.get(server.id) ?? null,
				peak: peakByServer.get(server.id) ?? null,
				tick: hasTicks ? (tickByServer.get(server.id) ?? null) : null,
				hasTicks,
				mspt: hasTicks ? (msptByServer.get(server.id) ?? null) : null,
			},
		]
	})
}

/**
 * The latest value of each server in a telemetry answer, or nothing while the answer is loading.
 *
 * @param response a `latest` telemetry answer, if it has loaded
 */
function latestOf(
	response: GameAnalyticsResponse | undefined
): Map<string, number | null> {
	return response === undefined ? new Map() : latestByServer(response)
}

/**
 * The Servers card: one row per registered server with its players online now and at peak, and
 * its tick rate. The network-wide player counts are read here without a server filter, since a
 * per-server breakdown cannot be filtered to one server. Clicking a row scopes the page to it.
 *
 * @param props the pin, range and selection of the page
 */
export function NetworkServers(props: NetworkServersProps) {
	const servers = useQuery(minecraftServersQuery(props.projectId, false))
	const presence = useQuery({
		...presenceQuery(props.projectId, {
			template: playerScope(undefined),
			range: props.range,
			presence: { measure: "presence_series", group_by: "server" },
			interval: "auto",
			pin: props.pin,
		}),
		refetchInterval: props.refetchInterval,
	})
	const tps = useQuery({
		...serverTelemetryQuery(
			props.projectId,
			serverMetric.tps,
			props.range,
			"latest"
		),
		refetchInterval: props.refetchInterval,
	})
	const regionTps = useQuery({
		...serverTelemetryQuery(
			props.projectId,
			serverMetric.regionTpsMin,
			props.range,
			"latest"
		),
		refetchInterval: props.refetchInterval,
	})
	const mspt = useQuery({
		...serverTelemetryQuery(
			props.projectId,
			serverMetric.mspt,
			props.range,
			"latest"
		),
		refetchInterval: props.refetchInterval,
	})

	const seriesList = presence.data?.presence?.series ?? []
	const currentByServer = new Map<string, number | null>()
	const peakByServer = new Map<string, number | null>()
	for (const series of seriesList) {
		const serverId = series.group?.server
		if (serverId !== undefined) {
			currentByServer.set(serverId, series.current ?? null)
			peakByServer.set(serverId, series.peak ?? null)
		}
	}
	const tickByServer = new Map([
		...latestOf(tps.data),
		...latestOf(regionTps.data),
	])
	const rows = serverTableRows(
		servers.data ?? [],
		currentByServer,
		peakByServer,
		tickByServer,
		latestOf(mspt.data)
	)
	const lowest = lowestTick(rows)
	const pending = servers.isPending || presence.isPending
	const error =
		servers.error ??
		presence.error ??
		tps.error ??
		regionTps.error ??
		mspt.error
	const state = presenceStateProps(
		{
			isPending: pending,
			error,
			refetch: () => {
				void servers.refetch()
				void presence.refetch()
				void tps.refetch()
				void regionTps.refetch()
				void mspt.refetch()
			},
		},
		presence.data,
		rows.length > 0
	)
	const truncated =
		(tps.data !== undefined && isTelemetryTruncated(tps.data)) ||
		(regionTps.data !== undefined && isTelemetryTruncated(regionTps.data)) ||
		(mspt.data !== undefined && isTelemetryTruncated(mspt.data))
	const notices = [
		...state.notices,
		...(truncated ? ["Some servers are left out of the telemetry."] : []),
	]
	return (
		<PlayerCard title="Servers">
			<GameQueryState {...state} notices={notices}>
				<div className="flex flex-col gap-4">
					{lowest !== undefined && (
						<dl className="text-sm">
							<dt className="text-muted-foreground">Lowest TPS</dt>
							<dd className="font-medium tabular-nums">
								{figure(lowest.tick, "number", 1, props.locale)}
								{" · "}
								{rows.find((row) => row.serverId === lowest.serverId)?.name}
							</dd>
						</dl>
					)}
					<Table>
						<TableHeader>
							<TableRow>
								<TableHead>Server</TableHead>
								<TableHead className="text-right">Online now</TableHead>
								<TableHead className="text-right">Peak</TableHead>
								<TableHead className="text-right">TPS</TableHead>
								<TableHead className="text-right">MSPT</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{rows.map((row) => (
								<TableRow
									key={row.serverId}
									data-state={
										row.serverId === props.serverId ? "selected" : undefined
									}
									className="cursor-pointer"
									onClick={() => props.onSelectServer(row.serverId)}
								>
									<TableCell>
										<button
											type="button"
											className="text-left font-medium hover:underline"
											onClick={(event) => {
												event.stopPropagation()
												props.onSelectServer(row.serverId)
											}}
										>
											{row.name}
										</button>
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{figure(row.current, "number", 0, props.locale)}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{figure(row.peak, "number", 0, props.locale)}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{row.hasTicks
											? figure(row.tick, "number", 1, props.locale)
											: "Needs the Paper plugin"}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{row.hasTicks
											? figure(row.mspt, "number", 1, props.locale)
											: "–"}
									</TableCell>
								</TableRow>
							))}
						</TableBody>
					</Table>
				</div>
			</GameQueryState>
		</PlayerCard>
	)
}
