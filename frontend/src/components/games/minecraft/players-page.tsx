import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { lazy, Suspense, useState } from "react"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { useLocale } from "@/components/locale-provider"
import { ServerSelect, serverOptionsOf } from "./server-select"
import { SectionTabs } from "@/components/section-tabs"
import { errorMessage } from "@/lib/api-error"
import type { PackPageProps } from "@/lib/pack-pages"
import { actorKindsQuery } from "@/lib/queries/actors"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import { isPlayerKindEnabled } from "@/lib/queries/players"
import { minecraftServersQuery } from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import { EmptyState } from "@/components/empty-state"
import { Skeleton } from "@/components/ui/skeleton"
import {
	PageColumn,
	PanelGrid,
	playersDisabledMessage,
	TablePanel,
} from "./page-kit"
import {
	PlayerEngagement,
	type PlayerSectionProps,
	PlayerTrends,
} from "./player-activity"
import { NewPlayerSources, PingByCountryCard } from "./player-geography"
import { ClientBrandsCard, ClientVersionsCard } from "./client-reports"
import { ActivityGridCard } from "./activity-grid"
import { PlayerSearch } from "./player-search"
import { PlaytimeRankingCard } from "./playtime-ranking"
import { RetentionRankingCard } from "./retention-ranking"
import {
	FirstSessionCard,
	PlaytimeCard,
	SecondSessionCard,
} from "./session-distribution"

/**
 * The country map card in its own chunk: the outlines it draws are large and only the Audience
 * view needs them.
 */
const CountryMapCard = lazy(() =>
	import("./player-country-map").then((module) => ({
		default: module.CountryMapCard,
	}))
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
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const kinds = useQuery(actorKindsQuery(projectId))
	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const servers = [
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	]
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
	const gameAnalyticsKey = ["projects", projectId, "game-analytics"] as const
	const loading = useIsFetching({ queryKey: gameAnalyticsKey }) > 0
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
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: gameAnalyticsKey })
				}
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
