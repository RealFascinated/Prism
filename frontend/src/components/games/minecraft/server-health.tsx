import { useQueries } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import type { FormatId } from "@/lib/formats"
import {
	hasBackendTelemetry,
	onlineGaugeOf,
	serverAnalyticsQuery,
	serverGauge,
	serverGaugeTemplate,
	serverMetric,
	singleValue,
	tickMetricOf,
	type ServerAggregation,
} from "@/lib/queries/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers"
import type { TimeRange } from "@/lib/time-range"
import { figure, PlayerCard } from "./player-activity"

/** The aggregations of each health row, in column order. */
const healthAggregations: ServerAggregation[] = ["latest", "avg", "max"]

/** One row of the health table: a gauge the server's software may or may not report. */
type HealthRow = {
	label: string
	metric: string
	format: FormatId
	decimals: number
	/** Whether only the Paper plugin reports this gauge, so the row is unavailable without it. */
	needsPaper: boolean
}

/** The props of the server health card. */
export type ServerHealthProps = {
	projectId: string
	server: MinecraftServer
	serverId: string
	range: TimeRange
	refetchInterval: number | false
	locale: string
}

/**
 * The rows of the health table for a server. Folia's tick gauge is its lowest region TPS, since it has
 * no global TPS.
 *
 * @param software the software the server registered with
 */
export function healthRowsOf(software: string | undefined): HealthRow[] {
	return [
		{
			label: "Players reported",
			metric: onlineGaugeOf(software),
			format: "number",
			decimals: 0,
			needsPaper: false,
		},
		{
			label: software === "folia" ? "Lowest region TPS" : "TPS",
			metric: tickMetricOf(software) ?? serverMetric.tps,
			format: "number",
			decimals: 1,
			needsPaper: true,
		},
		{
			label: "Milliseconds per tick",
			metric: serverMetric.mspt,
			format: "number",
			decimals: 1,
			needsPaper: true,
		},
		{
			label: "Heap used",
			metric: serverGauge.heapUsedBytes,
			format: "bytes",
			decimals: 1,
			needsPaper: true,
		},
		{
			label: "Loaded chunks",
			metric: serverGauge.loadedChunks,
			format: "number",
			decimals: 0,
			needsPaper: true,
		},
		{
			label: "Entities",
			metric: serverGauge.entities,
			format: "number",
			decimals: 0,
			needsPaper: true,
		},
	]
}

/**
 * The server's health table: its latest, average and highest reading of each gauge over the range.
 * A gauge the software cannot report reads as unavailable, never as zero.
 *
 * @param props the server, its range and refresh interval
 */
export function ServerHealth(props: ServerHealthProps) {
	const rows = healthRowsOf(props.server.software)
	const backend = hasBackendTelemetry(props.server.software)
	const available = (row: HealthRow) => !row.needsPaper || backend
	const queries = useQueries({
		queries: rows.flatMap((row) =>
			healthAggregations.map((aggregation) => ({
				...serverAnalyticsQuery(
					props.projectId,
					serverGaugeTemplate(props.serverId, row.metric, aggregation, []),
					props.range
				),
				enabled: available(row),
				refetchInterval: props.refetchInterval,
			}))
		),
	})
	const error = queries.find((query) => query.error)?.error
	const pending = queries.some(
		(query) => query.isPending && query.fetchStatus !== "idle"
	)
	const anyValue = queries.some(
		(query) => query.data !== undefined && singleValue(query.data) !== null
	)
	return (
		<PlayerCard title="Server health">
			<GameQueryState
				pending={pending}
				error={error}
				onRetry={() => queries.forEach((query) => void query.refetch())}
				empty={!anyValue}
				notices={[]}
			>
				<Table>
					<TableHeader>
						<TableRow>
							<TableHead>Gauge</TableHead>
							<TableHead className="text-right">Latest</TableHead>
							<TableHead className="text-right">Average</TableHead>
							<TableHead className="text-right">Peak</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row, rowIndex) => (
							<TableRow key={row.metric}>
								<TableCell>{row.label}</TableCell>
								{available(row) ? (
									healthAggregations.map((aggregation, column) => {
										const query =
											queries[rowIndex * healthAggregations.length + column]
										return (
											<TableCell
												key={aggregation}
												className="text-right tabular-nums"
											>
												{figure(
													query.data ? singleValue(query.data) : null,
													row.format,
													row.decimals,
													props.locale
												)}
											</TableCell>
										)
									})
								) : (
									<TableCell
										colSpan={3}
										className="text-right text-muted-foreground"
									>
										Needs the Paper plugin
									</TableCell>
								)}
							</TableRow>
						))}
					</TableBody>
				</Table>
			</GameQueryState>
		</PlayerCard>
	)
}
