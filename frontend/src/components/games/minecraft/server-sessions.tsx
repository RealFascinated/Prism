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
	tableFigures,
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
import { figure, Figures, PlayerCard } from "./player-activity"
import {
	AcquisitionCard,
	countryLabel,
	platformLabel,
} from "./network-rankings"

export const visitNotice =
	"Sessions are counted per server visit. Install the Prism Velocity plugin to count network sessions."

/** The props of the sessions card: the server, its range and the pin of the page's snapshot. */
export type ServerSessionsProps = {
	projectId: string
	serverId: string
	range: TimeRange
	pin: PresencePin
	refetchInterval: number | false
	locale: string
}

/** The session metrics the server's visits are counted with. */
const visitMetrics = [
	playerMetric.sessions,
	playerMetric.sessionsPerActor,
	playerMetric.avgSessionMs,
	playerMetric.medianSessionMs,
	playerMetric.connectedMs,
	playerMetric.activeMs,
]

/**
 * The server's visits: counts, length, joins and quits by reason, deaths by world and cause, and the
 * platform and country of the players who were active on the server in the range. Sessions are the
 * server's visits, so the visit notice explains them when no proxy reports network sessions.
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
				aggregation: "count",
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
				aggregation: "max",
				group_by: ["server"],
			},
			props.range
		),
		refetchInterval: props.refetchInterval,
	})
	const visits = useQuery({
		...playerQuery(
			props.projectId,
			sessionTemplate(visitMetrics, props.serverId),
			props.range
		),
		refetchInterval: props.refetchInterval,
	})
	const events = useQueries({
		queries: [
			{ eventName: "player.join", groupBy: [] },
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
	const [joins, quits, deaths] = events
	const figures = visits.data
		? tableFigures(visits.data)
		: new Map<string, number | null>()
	const showNotice =
		heartbeats.data !== undefined &&
		reporting.data !== undefined &&
		showsVisitNotice(
			singleValue(heartbeats.data),
			reportingServerCount(reporting.data)
		)
	const visitError = visits.error ?? events.find((query) => query.error)?.error
	const hasVisits = [...figures.values()].some((value) => value !== null)
	return (
		<PlayerCard title="Sessions">
			<GameQueryState
				pending={visits.isPending}
				error={visitError}
				onRetry={() => {
					void visits.refetch()
					events.forEach((query) => void query.refetch())
				}}
				empty={!hasVisits}
				notices={showNotice ? [visitNotice] : []}
			>
				<div className="flex flex-col gap-6">
					<Figures
						items={[
							{
								label: "Visits",
								value: figure(
									figures.get(playerMetric.sessions) ?? null,
									"number",
									0,
									props.locale
								),
							},
							{
								label: "Visits per player",
								value: figure(
									figures.get(playerMetric.sessionsPerActor) ?? null,
									"number",
									2,
									props.locale
								),
							},
							{
								label: "Average length",
								value: figure(
									figures.get(playerMetric.avgSessionMs) ?? null,
									"duration_ms",
									0,
									props.locale
								),
							},
							{
								label: "Median length",
								value: figure(
									figures.get(playerMetric.medianSessionMs) ?? null,
									"duration_ms",
									0,
									props.locale
								),
							},
							{
								label: "Connected",
								value: figure(
									figures.get(playerMetric.connectedMs) ?? null,
									"duration_ms",
									0,
									props.locale
								),
							},
							{
								label: "Active",
								value: figure(
									figures.get(playerMetric.activeMs) ?? null,
									"duration_ms",
									0,
									props.locale
								),
							},
							{
								label: "Joins",
								value: figure(
									joins.data ? singleValue(joins.data) : null,
									"number",
									0,
									props.locale
								),
							},
						]}
					/>
					<div className="grid gap-6 xl:grid-cols-2">
						<CountTable
							title="Quits by reason"
							columns={["Reason"]}
							response={quits.data}
							locale={props.locale}
						/>
						<CountTable
							title="Deaths by world and cause"
							columns={["World", "Cause"]}
							response={deaths.data}
							locale={props.locale}
						/>
					</div>
					<div className="grid gap-6 xl:grid-cols-2">
						<AcquisitionCard
							projectId={props.projectId}
							serverId={props.serverId}
							pin={props.pin}
							range={props.range}
							membership="window"
							dimension="platform"
							title="Platform"
							refetchInterval={props.refetchInterval}
							locale={props.locale}
							labelOf={platformLabel}
						/>
						<AcquisitionCard
							projectId={props.projectId}
							serverId={props.serverId}
							pin={props.pin}
							range={props.range}
							membership="window"
							dimension="country"
							title="Country"
							refetchInterval={props.refetchInterval}
							locale={props.locale}
							labelOf={(code) => countryLabel(code, props.locale)}
						/>
					</div>
				</div>
			</GameQueryState>
		</PlayerCard>
	)
}

/**
 * A table of event counts split by their property values, one column per property and a count.
 *
 * @param props.title the table's heading
 * @param props.columns the property headings, in the order the answer's group keys hold them
 * @param props.response the grouped count answer, if it has loaded
 * @param props.locale the locale counts are formatted in
 */
function CountTable({
	title,
	columns,
	response,
	locale,
}: {
	title: string
	columns: string[]
	response: GameAnalyticsResponse | undefined
	locale: string
}) {
	const rows = response ? tableRows(response) : []
	return (
		<div className="flex flex-col gap-2">
			<h3 className="text-sm font-medium">{title}</h3>
			<Table>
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
		</div>
	)
}
