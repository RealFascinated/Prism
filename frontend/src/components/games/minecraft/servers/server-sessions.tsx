import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/games/game-query-state"
import { TimeSeriesChart } from "@/components/panels/time-series-chart"
import { humanize } from "@/lib/panels/display"
import { deathCauseLabel } from "@/components/games/minecraft/players/player-history"
import { dailyBucketSeconds } from "@/lib/queries/players/players"
import type { PresencePin } from "@/lib/queries/servers/network"
import {
	proxyHeartbeatEvent,
	reportingServerCount,
	serverAnalyticsQuery,
	dailyServerEventTemplate,
	type ServerVisitEvent,
	serverGauge,
	showsVisitNotice,
	singleValue,
} from "@/lib/queries/servers/server-analytics"
import { previousPeriodTotal } from "@/lib/format/previous-period"
import type { TimeRange } from "@/lib/format/time-range"
import { AcquisitionCard } from "@/components/games/minecraft/network/network-rankings"
import {
	ChartPanel,
	PanelGrid,
	SectionHeading,
} from "@/components/games/minecraft/page-kit"

const visitNotice =
	"Install the Prism proxy plugin (Velocity or BungeeCord) to count network sessions."

export type ServerSessionsProps = {
	projectId: string
	serverId: string
	range: TimeRange
	/** The period before `range`, whose daily totals are overlaid when comparing; null when it has none. */
	previousRange: TimeRange | null
	compare: boolean
	pin: PresencePin
	refetchInterval: number | false
	locale: string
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
				<DailyEvents {...props} eventName="player.quit" />
				<DailyEvents {...props} eventName="player.death" />
			</PanelGrid>
		</>
	)
}

function DailyEvents({
	projectId,
	serverId,
	range,
	previousRange,
	compare,
	refetchInterval,
	locale,
	eventName,
}: ServerSessionsProps & { eventName: ServerVisitEvent }) {
	const comparing = compare && previousRange !== null
	const query = useQuery({
		...serverAnalyticsQuery(
			projectId,
			dailyServerEventTemplate(serverId, eventName),
			range
		),
		refetchInterval,
	})
	const previousQuery = useQuery({
		...serverAnalyticsQuery(
			projectId,
			dailyServerEventTemplate(serverId, eventName),
			previousRange ?? range
		),
		enabled: comparing,
		refetchInterval,
	})
	const quits = eventName === "player.quit"
	const response = query.data
	const timestamps = response?.timestamps ?? []
	const series = (response?.series ?? []).map(({ group, values }) => ({
		name: quits
			? humanize(group.reason || "Unknown reason")
			: deathCauseLabel(group.damage_type || "Unknown cause"),
		values,
	}))
	// Added only once the previous answer has loaded, so a pending or failed one never blocks the chart.
	const overlays =
		comparing && previousQuery.data !== undefined
			? [
					previousPeriodTotal(
						(previousQuery.data.series ?? []).map((line) => line.values),
						timestamps.length
					),
				]
			: []
	return (
		<ChartPanel title={quits ? "Quits by reason" : "Deaths"}>
			<GameQueryState
				layout="chart"
				pending={query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				empty={!series.some((line) => line.values.some((count) => count > 0))}
				emptyMessage={
					quits ? "No quits in this range." : "No deaths in this range."
				}
			>
				{response && (
					<TimeSeriesChart
						label={quits ? "Quits by reason" : "Deaths"}
						type="bar"
						className="h-full w-full"
						timestamps={timestamps}
						bucketSeconds={dailyBucketSeconds}
						from={Date.parse(response.from) / 1000}
						to={Date.parse(response.to) / 1000}
						series={[...series, ...overlays]}
						legend="top"
						format={{ id: "number", decimals: 0 }}
						locale={locale}
					/>
				)}
			</GameQueryState>
		</ChartPanel>
	)
}
