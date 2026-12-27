import { useServerQueries } from "@/components/games/minecraft/servers/use-server-queries"
import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/games/game-query-state"
import { ServersTable } from "@/components/games/minecraft/servers/servers-table"
import { presenceQuery, type PresencePin } from "@/lib/queries/servers/network"
import { playerScope } from "@/lib/queries/players/players"
import {
	buildServerRows,
	latestByServer,
	isProxySoftware,
	proxyOnlineNowQuery,
	serverOnlineCounts,
	scopeRowsToServer,
	telemetryMetrics,
	serverTelemetryQuery,
	type ServerTelemetry,
} from "@/lib/queries/servers/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers/servers"
import type { GamePageSearch } from "@/lib/queries/games/game-page"
import type { TimeRange } from "@/lib/format/time-range"
import { TablePanel } from "@/components/games/minecraft/page-kit"

type NetworkServersTableProps = {
	projectId: string
	servers: readonly MinecraftServer[]
	serverId: string | undefined
	range: TimeRange
	search: GamePageSearch
	pin: PresencePin | undefined
	now: number
	refetchInterval: number | false
	locale: string
	listPending: boolean
	listError: unknown
	onRetryList: () => void
}

export function NetworkServersTable(props: NetworkServersTableProps) {
	const latestQueries = useServerQueries({
		queries: telemetryMetrics.map((metric) => ({
			...serverTelemetryQuery(props.projectId, metric, props.range, "latest"),
			refetchInterval: props.refetchInterval,
		})),
	})
	const onlineQuery = useQuery({
		...presenceQuery(props.projectId, {
			template: playerScope(undefined),
			range: props.range,
			presence: { measure: "presence_series", group_by: "server" },
			interval: "auto",
			pin: props.pin,
		}),
		enabled: props.pin !== undefined,
	})
	const hasProxy = props.servers.some((server) =>
		isProxySoftware(server.software)
	)
	const proxyOnline = useQuery({
		...proxyOnlineNowQuery(props.projectId),
		enabled: hasProxy,
		refetchInterval: props.refetchInterval,
	})
	const telemetry: ServerTelemetry = { latest: {}, series: {} }
	telemetryMetrics.forEach((metric, index) => {
		const latest = latestQueries[index].data
		if (latest) {
			telemetry.latest[metric] = latestByServer(latest)
		}
	})
	const clock = Math.max(
		props.now,
		...latestQueries.map((query) => query.dataUpdatedAt)
	)
	const rows = scopeRowsToServer(
		buildServerRows(props.servers, clock, telemetry),
		props.serverId
	).filter((row) => row.status !== "deleted")
	const pending =
		props.listPending ||
		latestQueries.some((query) => query.isPending) ||
		(props.pin !== undefined && onlineQuery.isPending) ||
		(hasProxy && proxyOnline.isPending)
	const error =
		props.listError ??
		latestQueries.find((query) => query.error)?.error ??
		onlineQuery.error ??
		proxyOnline.error
	const retry = () => {
		props.onRetryList()
		for (const query of latestQueries) {
			if (query.error) {
				void query.refetch()
			}
		}
		if (onlineQuery.error) {
			void onlineQuery.refetch()
		}
		if (proxyOnline.error) {
			void proxyOnline.refetch()
		}
	}
	return (
		<TablePanel title="Servers">
			<GameQueryState
				layout="table"
				pending={pending}
				error={error}
				onRetry={retry}
				empty={rows.length === 0}
				emptyMessage="No servers have registered with this project yet."
			>
				<ServersTable
					search={props.search}
					rows={rows}
					onlineByServer={serverOnlineCounts(
						props.servers,
						onlineQuery.data,
						proxyOnline.data
					)}
					locale={props.locale}
				/>
			</GameQueryState>
		</TablePanel>
	)
}
