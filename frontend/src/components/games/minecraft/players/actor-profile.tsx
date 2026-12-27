import { PlayerHead } from "@/components/games/minecraft/players/player-head"
import { CopyButton } from "@/components/shared/copy-button"
import { TimeSeriesChart } from "@/components/panels/time-series-chart"
import { countryName, platformName } from "@/lib/games/game-values"
import { humanize } from "@/lib/panels/display"
import { queryKeys } from "@/lib/queries/keys"
import { useMinecraftServers } from "@/lib/queries/servers/servers"
import { serverOptionsOf } from "@/components/games/minecraft/servers/server-select"
import { WeekGrid } from "@/components/games/minecraft/players/activity-grid"
import {
	deathCauseLabel,
	PlayerHistory,
} from "@/components/games/minecraft/players/player-history"
import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { GamePageToolbar } from "@/components/games/game-page-toolbar"
import { GameQueryState } from "@/components/games/game-query-state"
import { Timestamp } from "@/components/shared/timestamp"
import { useLocale } from "@/components/providers/locale-provider"
import { ApiError } from "@/lib/http/api-error"
import type { PackPageProps } from "@/lib/games/pack-pages"
import {
	actorProfileQuery,
	type ActorProfile,
	playerActivityQuery,
	type PlayerActivity,
} from "@/lib/queries/players/actor-profile"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import {
	playerKind,
	protocolLabelOf,
	protocolVersionsQuery,
} from "@/lib/queries/players/players"
import {
	profileActivityOf,
	traitRowsOf,
	playtimeOf,
	visitTotals,
	voteStreaks,
} from "@/lib/queries/players/profile-activity"
import {
	Facts,
	ChartPanel,
	FigureBar,
	figure,
	ListPanel,
	PageColumn,
	PanelGrid,
	processingMessage,
} from "@/components/games/minecraft/page-kit"

/** The API code of a player with no retained profile in the project. */
const profileNotFoundCode = "actor_profile_not_found"

export type ActorProfilePageProps = Pick<
	PackPageProps,
	"projectId" | "now" | "search" | "onSearchChange"
> & {
	actorId: string
}

/**
 * The player profile page: one player's latest traits and its session activity.
 *
 * @param props the project, the page range and URL state, and the player the route names
 */
export function ActorProfilePage({
	projectId,
	now,
	search,
	onSearchChange,
	actorId,
}: ActorProfilePageProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const query = useQuery({
		...actorProfileQuery(projectId, playerKind, actorId),
		refetchInterval: gameRefreshIntervalMs(search),
	})
	const history = useQuery({
		...playerActivityQuery(projectId, actorId, resolveGameRange(search, now)),
		refetchInterval: gameRefreshIntervalMs(search),
	})
	const playerName = query.data?.traits.player_name
	const profileKey = queryKeys.actorProfileAll(projectId)
	const loading = useIsFetching({ queryKey: profileKey }) > 0
	const missingTraits =
		query.error instanceof ApiError && query.error.code === profileNotFoundCode

	const hasActivity =
		history.data &&
		(history.data.sessions.length > 0 ||
			history.data.visits.length > 0 ||
			history.data.events.length > 0)
	const missingPlayer =
		missingTraits && history.data?.status === "ok" && !hasActivity
	return (
		<PageColumn>
			<GamePageToolbar
				title={
					typeof playerName === "string" && playerName
						? playerName
						: "Player profile"
				}
				titleAccessory={
					(query.data || hasActivity) && <PlayerHead actorId={actorId} />
				}
				search={search}
				now={now}
				loading={loading}
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: profileKey })
				}
				onSearchChange={onSearchChange}
			/>
			<GameQueryState
				pending={query.isPending || history.isPending}
				error={missingTraits ? history.error : (query.error ?? history.error)}
				onRetry={() => {
					void query.refetch()
					void history.refetch()
				}}
				empty={missingPlayer}
				emptyMessage="No profile for this player."
			>
				{history.data && (
					<ProfileBody
						key={actorId}
						profile={query.data}
						activity={history.data}
						actorId={actorId}
						projectId={projectId}
						locale={locale}
					/>
				)}
			</GameQueryState>
		</PageColumn>
	)
}

function ProfileBody({
	profile,
	activity,
	actorId,
	projectId,
	locale,
}: {
	profile: ActorProfile | undefined
	activity: PlayerActivity
	actorId: string
	projectId: string
	locale: string
}) {
	const { servers: allServers } = useMinecraftServers(projectId)
	const servers = serverOptionsOf(allServers)
	const stats = activity.statistics
	const protocols = useQuery({
		...protocolVersionsQuery(),
		enabled: !!stats?.version,
	})
	const seen = profile && profileActivityOf(profile).figures
	const traits = traitRowsOf(profile?.traits ?? {}).filter(
		(row) => row.key !== "player_uuid" && row.key !== "player_name"
	)
	const duration = (value: number | null) =>
		figure(value, "duration_ms", 0, locale)
	const totals = visitTotals(activity.sessions)
	const timeline = playtimeOf(activity)
	const latest = activity.sessions.at(0)
	const open = latest?.reason === "open"
	const currentServer = activity.visits.find(
		(visit) => visit.reason === "open"
	)?.server
	const identity = (
		<ListPanel
			title="Player"
			action={<CopyButton text={actorId} label="Copy UUID" size="xs" />}
		>
			<Facts
				valuePlacement="beside"
				items={[
					{
						label: "UUID",
						value: (
							<span className="font-mono text-xs" title={actorId}>
								{actorId}
							</span>
						),
					},
					{
						label: "First seen",
						value: seen?.firstSeen ? <Timestamp value={seen.firstSeen} /> : "–",
					},
					{
						label: "Last seen",
						value: seen?.lastSeen ? <Timestamp value={seen.lastSeen} /> : "–",
					},
					...(open
						? [
								{
									label: "Open session",
									value: currentServer
										? (servers[currentServer] ?? "Unknown server")
										: "Network",
								},
							]
						: []),
					...(stats && stats.names.length > 1
						? [{ label: "Names seen", value: stats.names.join(", ") }]
						: []),
					...traits.map((row) => ({
						label: humanize(row.key),
						value: row.key === "platform" ? platformName(row.value) : row.value,
					})),
				]}
			/>
		</ListPanel>
	)
	if (!stats || activity.status !== "ok") {
		return (
			<PageColumn>
				<div className="w-full max-w-md">{identity}</div>
				<ListPanel title="Session history">
					<p className="text-sm text-muted-foreground">
						{activity.status === "building"
							? processingMessage
							: activity.status === "ok"
								? "No sessions in this range."
								: "Session history is unavailable for this range."}
					</p>
				</ListPanel>
			</PageColumn>
		)
	}
	const voting = voteStreaks(stats.vote_days, activity.to)
	const series = [
		{ name: "Connected", values: timeline.connected },
		...(totals.active === null
			? []
			: [{ name: "Active", values: timeline.active }]),
	]
	return (
		<PageColumn>
			{activity.truncated && (
				<p className="text-sm text-muted-foreground">
					Showing the latest 5,000 sessions and visits. Shorten the range for
					complete playtime totals.
				</p>
			)}
			<PanelGrid columns={3}>
				{identity}
				<ListPanel title="Client and connection">
					<Facts
						items={[
							{
								label: "Platform",
								value: stats.platform ? platformName(stats.platform) : "–",
							},
							{
								label: "Version",
								value: stats.version
									? protocolLabelOf(stats.version, protocols.data ?? [])
									: "–",
							},
							{
								label: "Client",
								value: stats.brand ? humanize(stats.brand) : "–",
							},
							{
								label: "Country",
								value: stats.country ? countryName(stats.country, locale) : "–",
							},
							{ label: "First join host", value: stats.host ?? "–" },
							{
								label: "Average / peak ping",
								value:
									stats.ping_ms != null && stats.peak_ping_ms != null
										? `${Math.round(stats.ping_ms)} / ${stats.peak_ping_ms} ms`
										: "–",
							},
						]}
					/>
				</ListPanel>
				<ListPanel title="In game">
					<Facts
						items={[
							{ label: "Server switches", value: stats.switches },
							{ label: "Deaths", value: stats.deaths },
							{
								label: "Most common cause",
								value: stats.cause ? deathCauseLabel(stats.cause) : "–",
							},
							{ label: "Votes", value: stats.votes },
							{
								label: "Voting streak",
								value: `${voting.current}d · Best ${voting.longest}d`,
							},
							{ label: "Top voting site", value: stats.site ?? "–" },
							{ label: "Longest session", value: duration(totals.longest) },
						]}
					/>
				</ListPanel>
			</PanelGrid>
			<ChartPanel
				title={
					timeline.bucketSeconds === 3600 ? "Hourly playtime" : "Daily playtime"
				}
				figures={
					<FigureBar
						items={[
							{
								label: "Sessions",
								value: String(activity.sessions.length),
								detail:
									totals.average === null
										? "No complete sessions"
										: `${duration(totals.average)} average`,
							},
							{
								label: "Connected",
								value: duration(totals.connected),
								detail: `${activity.visits.length} server visits`,
							},
							{
								label: "Active",
								value: duration(totals.active),
								detail:
									totals.active != null &&
									totals.connected > 0 &&
									activity.sessions.every(
										(session) => session.active_ms != null
									)
										? `${Math.round((totals.active / totals.connected) * 100)}% of connected time`
										: "Where reported",
							},
							{
								label: "Days played",
								value: String(timeline.days),
								detail: `${timeline.current}d streak · Best ${timeline.longest}d`,
							},
						]}
					/>
				}
			>
				{activity.hours.length === 0 ? (
					<p className="grid h-full place-items-center text-sm text-muted-foreground">
						No playtime in this range.
					</p>
				) : (
					<TimeSeriesChart
						className="h-full w-full"
						type="line"
						smooth={false}
						areaFill="flat"
						timestamps={timeline.timestamps}
						bucketSeconds={timeline.bucketSeconds}
						from={timeline.from}
						to={timeline.to}
						series={series}
						legend={series.length > 1 ? "top" : "hidden"}
						format={{ id: "duration_ms", decimals: 0 }}
						locale={locale}
					/>
				)}
			</ChartPanel>
			<PlayerHistory
				activity={activity}
				servers={servers}
				locale={locale}
				grid={
					<WeekGrid
						values={timeline.weekdays}
						locale={locale}
						label={(weekday, day, hour) =>
							`${weekday} ${String(hour).padStart(2, "0")}:00 UTC · ${duration(timeline.weekdays[day][hour])}`
						}
					/>
				}
			/>
		</PageColumn>
	)
}
