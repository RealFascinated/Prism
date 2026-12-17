import { useQuery, useQueries } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import {
	playerMetric,
	playerQuery,
	sessionTemplate,
} from "@/lib/queries/players"
import type { PresencePin } from "@/lib/queries/network"
import {
	proxyHeartbeatEvent,
	reportingServerCount,
	serverAnalyticsQuery,
	serverEventTemplate,
	serverGauge,
	showsVisitNotice,
	singleValue,
	tableRows,
} from "@/lib/queries/server-analytics"
import type { TimeRange } from "@/lib/time-range"
import { AcquisitionCard } from "./network-rankings"
import {
	PanelGrid,
	SectionHeading,
	TablePanel,
	figure,
	panelTableClassName,
} from "./page-kit"

export const visitNotice =
	"Install the Prism proxy plugin (Velocity or BungeeCord) to count network sessions."

export type ServerSessionsProps = {
	projectId: string
	serverId: string
	range: TimeRange
	pin: PresencePin
	refetchInterval: number | false
	locale: string
}

/** The session metrics the server's visits are counted with; they share one query shape. */
const visitMetrics = [
	playerMetric.sessions,
	playerMetric.sessionsPerActor,
	playerMetric.avgSessionMs,
	playerMetric.medianSessionMs,
]

/**
 * The visit figures of one server over the range: visits, visits per player and their length.
 *
 * @param projectId the project from the route
 * @param serverId the server the page is scoped to
 * @param range the page range
 */
export function serverVisitsQuery(
	projectId: string,
	serverId: string,
	range: TimeRange
) {
	return playerQuery(projectId, sessionTemplate(visitMetrics, serverId), range)
}

/**
 * The server's visits section: who visited (platform and country of the players active on the
 * server in the range), how visits ended, and deaths by world and cause. Without a proxy the
 * sessions are the server's visits, and the section says so.
 *
 * @param props the server, its range and the page's snapshot pin
 */
export function ServerSessions(props: ServerSessionsProps) {
	const heartbeats = useQuery({
		...serverAnalyticsQuery(
			props.projectId,
			{
				source: "events",
				event_name: proxyHeartbeatEvent,
				metrics: [{ key: "value", aggregation: "count" }],
			},
			props.range
		),
		refetchInterval: props.refetchInterval,
	})
	const reporting = useQuery({
		...serverAnalyticsQuery(
			props.projectId,
			{
				source: "metrics",
				metric: serverGauge.online,
				metrics: [{ key: "value", aggregation: "max" }],
				group_by: ["server"],
			},
			props.range
		),
		refetchInterval: props.refetchInterval,
	})
	const events = useQueries({
		queries: [
			{ eventName: "player.quit", groupBy: ["reason"] },
			{ eventName: "player.death", groupBy: ["world", "death_cause"] },
		].map((event) => ({
			...serverAnalyticsQuery(
				props.projectId,
				serverEventTemplate(props.serverId, event.eventName, event.groupBy),
				props.range
			),
			refetchInterval: props.refetchInterval,
		})),
	})
	const [quits, deaths] = events
	const showNotice =
		heartbeats.data !== undefined &&
		reporting.data !== undefined &&
		showsVisitNotice(
			singleValue(heartbeats.data),
			reportingServerCount(reporting.data)
		)
	const acquisition = {
		projectId: props.projectId,
		serverId: props.serverId,
		pin: props.pin,
		range: props.range,
		membership: "window" as const,
		refetchInterval: props.refetchInterval,
		locale: props.locale,
	}
	return (
		<>
			<div className="flex flex-wrap items-baseline justify-between gap-x-4">
				<SectionHeading title="Visits" />
				{showNotice && (
					<p className="text-xs text-muted-foreground">{visitNotice}</p>
				)}
			</div>
			<PanelGrid columns={2}>
				<AcquisitionCard
					{...acquisition}
					dimension="platform"
					title="Platform"
				/>
				<AcquisitionCard
					{...acquisition}
					dimension="country"
					title="Countries"
				/>
				<CountTable
					title="Quits by reason"
					columns={["Reason"]}
					query={quits}
					emptyMessage="No quits in this range."
					locale={props.locale}
				/>
				<CountTable
					title="Deaths"
					columns={["World", "Cause"]}
					query={deaths}
					emptyMessage="No deaths in this range."
					locale={props.locale}
				/>
			</PanelGrid>
		</>
	)
}

/**
 * A table of event counts split by their property values, one column per property and a count,
 * the largest first.
 *
 * @param props.title the table's heading
 * @param props.columns the property headings, in the order the answer's group keys hold them
 * @param props.query the grouped count query
 * @param props.locale the locale counts are formatted in
 */
function CountTable({
	title,
	columns,
	query,
	emptyMessage,
	locale,
}: {
	title: string
	columns: string[]
	query: {
		data: GameAnalyticsResponse | undefined
		isPending: boolean
		error: unknown
		refetch: () => unknown
	}
	emptyMessage: string
	locale: string
}) {
	const rows = [...(query.data ? tableRows(query.data) : [])].sort(
		(left, right) => (right.value ?? 0) - (left.value ?? 0)
	)
	return (
		<TablePanel title={title} className="h-full">
			<GameQueryState
				layout="table"
				pending={query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				empty={rows.length === 0}
				emptyMessage={emptyMessage}
			>
				<Table className={panelTableClassName}>
					<TableHeader>
						<TableRow>
							{columns.map((column) => (
								<TableHead key={column}>{column}</TableHead>
							))}
							<TableHead className="text-right">Count</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.keys.map(String).join("|")}>
								{columns.map((column, index) => (
									<TableCell key={column}>
										{String(row.keys[index] ?? "")}
									</TableCell>
								))}
								<TableCell className="text-right tabular-nums">
									{figure(row.value, "number", 0, locale)}
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}
