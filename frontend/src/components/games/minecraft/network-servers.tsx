import { useQueries, useQuery } from "@tanstack/react-query"
import { Link, useParams } from "@tanstack/react-router"
import { ChevronRight } from "lucide-react"
import { GameQueryState } from "@/components/game-query-state"
import { Badge } from "@/components/ui/badge"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import { presenceQuery, type PresencePin } from "@/lib/queries/network"
import { playerScope } from "@/lib/queries/players"
import {
	buildServerRows,
	latestByServer,
	proxyHierarchyText,
	scopeRowsToServer,
	serverMetric,
	serverTelemetryQuery,
	softwareLabel,
	type ServerMetric,
	type ServerTelemetry,
} from "@/lib/queries/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers"
import type { TimeRange } from "@/lib/time-range"
import { serverRowLabel } from "./server-labels"
import { TablePanel, figure, panelTableClassName } from "./page-kit"

const telemetryMetrics: ServerMetric[] = [
	serverMetric.tps,
	serverMetric.regionTpsMin,
	serverMetric.mspt,
]

type NetworkServersTableProps = {
	projectId: string
	servers: readonly MinecraftServer[]
	serverId: string | undefined
	range: TimeRange
	pin: PresencePin
	now: number
	refetchInterval: number | false
	locale: string
	listPending: boolean
	listError: unknown
	onRetryList: () => void
}

/**
 * The compact server list under the Network lead: every visible server with its software,
 * current online count, tick rate and MSPT p95, plus a link with a chevron to its own page.
 *
 * @param props the project, server list, page range and shared snapshot pin
 */
export function NetworkServersTable(props: NetworkServersTableProps) {
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const latestQueries = useQueries({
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
	const onlineByServer = new Map<string, number | null>()
	for (const series of onlineQuery.data?.presence?.series ?? []) {
		const serverId = series.group?.server
		if (serverId !== undefined) {
			onlineByServer.set(serverId, series.current)
		}
	}
	const pending =
		props.listPending ||
		latestQueries.some((query) => query.isPending) ||
		onlineQuery.isPending
	const error =
		props.listError ??
		latestQueries.find((query) => query.error)?.error ??
		onlineQuery.error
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
				<Table className={panelTableClassName}>
					<caption className="sr-only">
						Registered servers with online players and tick health
					</caption>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Server</TableHead>
							<TableHead scope="col">Software</TableHead>
							<TableHead scope="col" className="text-right">
								Online
							</TableHead>
							<TableHead scope="col" className="text-right">
								TPS
							</TableHead>
							<TableHead scope="col" className="text-right">
								MSPT P95
							</TableHead>
							<TableHead scope="col" className="w-0">
								<span className="sr-only">Open server</span>
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => {
							const name = serverRowLabel(row).name
							const hierarchy = proxyHierarchyText(row.proxyLink)
							const params = { orgSlug, projectSlug, serverId: row.id }
							return (
								<TableRow key={row.id}>
									<TableCell>
										<div className="font-medium">
											<Link
												className="underline-offset-4 hover:underline"
												to="/$orgSlug/$projectSlug/servers/$serverId"
												params={params}
											>
												{name}
											</Link>
										</div>
										{hierarchy !== null && (
											<div className="text-xs text-muted-foreground">
												{hierarchy}
											</div>
										)}
									</TableCell>
									<TableCell>
										<Badge variant="outline">
											{softwareLabel(row.software)}
										</Badge>
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{figure(
											onlineByServer.get(row.id) ?? null,
											"number",
											0,
											props.locale
										)}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{row.tickMetric === undefined
											? "–"
											: figure(row.tickValue, "number", 1, props.locale)}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{row.tickMetric === undefined
											? "–"
											: figure(row.msptValue, "number", 1, props.locale)}
									</TableCell>
									<TableCell className="w-0 text-right whitespace-nowrap">
										<Link
											className="inline-flex items-center gap-0.5 text-sm font-medium text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
											to="/$orgSlug/$projectSlug/servers/$serverId"
											params={params}
											aria-label={`View ${name}`}
										>
											View
											<ChevronRight className="size-4" aria-hidden="true" />
										</Link>
									</TableCell>
								</TableRow>
							)
						})}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}

/** The online answer's current count for a server, or null when the answer has none. */
export function onlineCountOf(
	response: GameAnalyticsResponse | undefined,
	serverId: string
): number | null {
	const series = response?.presence?.series?.find(
		(candidate) => candidate.group?.server === serverId
	)
	return series?.current ?? null
}
