import { useQuery } from "@tanstack/react-query"
import { lazy, Suspense, useState } from "react"
import {
	GamePageToolbar,
	useGameAnalyticsRefresh,
} from "@/components/games/game-page-toolbar"
import { useLocale } from "@/components/providers/locale-provider"
import {
	ServerSelect,
	serverOptionsOf,
} from "@/components/games/minecraft/servers/server-select"
import { SectionTabs } from "@/components/shell/section-tabs"
import { errorMessage } from "@/lib/http/api-error"
import type { PackPageProps } from "@/lib/games/pack-pages"
import { actorKindsQuery } from "@/lib/queries/actors"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import { isPlayerKindEnabled } from "@/lib/queries/players/players"
import { useMinecraftServers } from "@/lib/queries/servers/servers"
import { shiftTimeRange } from "@/lib/format/time-range"
import { EmptyState } from "@/components/shared/empty-state"
import { Skeleton } from "@/components/ui/skeleton"
import {
	PageColumn,
	PanelGrid,
	playersDisabledMessage,
	TablePanel,
} from "@/components/games/minecraft/page-kit"
import {
	PlayerEngagement,
	type PlayerSectionProps,
	PlayerTrends,
} from "@/components/games/minecraft/players/player-activity"
import {
	NewPlayerSources,
	PingByCountryCard,
} from "@/components/games/minecraft/players/player-geography"
import {
	ClientBrandsCard,
	ClientVersionsCard,
} from "@/components/games/minecraft/players/client-reports"
import { ActivityGridCard } from "@/components/games/minecraft/players/activity-grid"
import { PlayerSearch } from "@/components/games/minecraft/players/player-search"
import { PlaytimeRankingCard } from "@/components/games/minecraft/players/playtime-ranking"
import { RetentionRankingCard } from "@/components/games/minecraft/retention/retention-ranking"
import {
	FirstSessionCard,
	PlaytimeCard,
	SecondSessionCard,
} from "@/components/games/minecraft/players/session-distribution"

/**
 * The country map card in its own chunk: the outlines it draws are large and only the Audience
 * view needs them.
 */
const CountryMapCard = lazy(() =>
	import("@/components/games/minecraft/players/player-country-map").then(
		(module) => ({
			default: module.CountryMapCard,
		})
	)
)

/** The country map card's frame while its chunk loads, with the map's aspect ratio (360 by 140) and room for the legend and hover line. */
function CountryMapFallback() {
	return (
		<TablePanel title="New players by country">
			<div className="flex flex-col gap-3 px-4 pb-4">
				<Skeleton className="aspect-[360/140] w-full" />
				<div className="h-4" />
				<div className="h-5" />
			</div>
		</TablePanel>
	)
}

/** The three grouped views of the Players page. */
type PlayerView = "activity" | "sessions" | "audience"

const playerViews = [
	{ value: "activity", label: "Activity" },
	{ value: "sessions", label: "Sessions" },
	{ value: "audience", label: "Audience" },
] as const satisfies readonly { value: PlayerView; label: string }[]

/**
 * The Players page: the network's players by default, narrowed to one server by the server filter.
 * Its sections are grouped into Activity, Sessions and Audience views, with the trends panel kept
 * on the Activity view. Every block reads its own answer, so a failed block retries alone.
 *
 * @param props the project, the page range and URL state from the route
 */
export function PlayersPage({
	projectId,
	now,
	search,
	onSearchChange,
}: PackPageProps) {
	const locale = useLocale()
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const kinds = useQuery(actorKindsQuery(projectId))
	const { servers } = useMinecraftServers(projectId)
	const playersOff =
		kinds.data !== undefined && !isPlayerKindEnabled(kinds.data)
	const [view, setView] = useState<PlayerView>("activity")
	const section: PlayerSectionProps = {
		projectId,
		range,
		serverId: search.server,
		refetchInterval: gameRefreshIntervalMs(search),
		kinds,
		ready: kinds.isSuccess,
		disabledMessage: playersOff ? playersDisabledMessage : undefined,
		locale,
	}
	const { loading, refresh } = useGameAnalyticsRefresh(projectId)
	const serverOptions = serverOptionsOf(servers)
	const compare = search.compare === true

	return (
		<PageColumn>
			<GamePageToolbar
				title="Players"
				filters={
					<ServerSelect
						id="players-server"
						serverId={search.server}
						options={serverOptions}
						onChange={(server) => onSearchChange({ server })}
					/>
				}
				comparable
				search={search}
				now={now}
				loading={loading}
				onRefresh={refresh}
				onSearchChange={onSearchChange}
			/>
			{kinds.isError && (
				<p className="text-sm text-destructive">{errorMessage(kinds.error)}</p>
			)}
			{playersOff ? (
				<EmptyState title={playersDisabledMessage} />
			) : (
				<>
					<div className="flex flex-wrap items-center justify-between gap-3">
						<SectionTabs
							sections={playerViews}
							value={view}
							onValueChange={setView}
						/>
						<PlayerSearch key={projectId} projectId={projectId} range={range} />
					</div>
					{view === "activity" && (
						<>
							<PlayerTrends
								section={section}
								previousRange={previousRange}
								compare={compare}
							/>
							<PanelGrid columns={2}>
								<PlayerEngagement {...section} />
								<ActivityGridCard section={section} />
							</PanelGrid>
							<PlaytimeRankingCard section={section} />
							<RetentionRankingCard section={section} />
						</>
					)}
					{view === "sessions" && (
						<>
							<PanelGrid columns={2}>
								<FirstSessionCard section={section} />
								<SecondSessionCard section={section} />
							</PanelGrid>
							<PlaytimeCard section={section} />
						</>
					)}
					{view === "audience" && (
						<>
							<Suspense fallback={<CountryMapFallback />}>
								<CountryMapCard section={section} />
							</Suspense>
							<PanelGrid columns={2}>
								<NewPlayerSources section={section} />
								<PingByCountryCard section={section} />
							</PanelGrid>
							<PanelGrid columns={2}>
								<ClientVersionsCard section={section} />
								<ClientBrandsCard section={section} />
							</PanelGrid>
						</>
					)}
				</>
			)}
		</PageColumn>
	)
}
