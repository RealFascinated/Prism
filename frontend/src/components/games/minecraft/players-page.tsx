import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
import { PageHeader } from "@/components/page-header"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import { errorMessage } from "@/lib/api-error"
import type { PackPageProps } from "@/lib/pack-pages"
import { actorKindsQuery } from "@/lib/queries/actors"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import { isPlayerKindEnabled } from "@/lib/queries/players"
import {
	minecraftServersQuery,
	type MinecraftServer,
} from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import {
	NewAndReturningCard,
	PlayerActivityChart,
	type PlayerSectionProps,
	PlaytimeCard,
	PlayersCard,
	RetentionCard,
	SessionsCard,
} from "./player-activity"
import { PlayerGeography } from "./player-geography"

/** The text every section shows when the project does not enable players. */
const playersDisabledMessage = "Player tracking is turned off for this project."

/** The server choice that clears the server filter. */
export const allServers = "all"

/**
 * The server filter options: every active and archived server, by name. Two servers that share a
 * name are told apart by the start of their ID.
 *
 * @param servers the project's active and archived servers
 */
export function serverOptionsOf(
	servers: readonly MinecraftServer[]
): Record<string, string> {
	const nameCounts = new Map<string, number>()
	for (const server of servers) {
		const name = server.name ?? server.id ?? ""
		nameCounts.set(name, (nameCounts.get(name) ?? 0) + 1)
	}
	const options: Record<string, string> = { [allServers]: "All servers" }
	for (const server of servers) {
		if (server.id === undefined) {
			continue
		}
		const name = server.name ?? server.id
		const shared = (nameCounts.get(name) ?? 0) > 1
		options[server.id] = shared ? `${name} (${server.id.slice(0, 8)})` : name
	}
	return options
}

/**
 * The Players page: the network's players by default, narrowed to one server by the server filter.
 * Every card reads its own answer, so a failed card retries alone, and each card states when its
 * history is still building or its day 7 has not passed.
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
	const section: PlayerSectionProps = {
		projectId,
		range,
		serverId: search.server,
		refetchInterval: gameRefreshIntervalMs(search),
		ready: kinds.isSuccess,
		disabledMessage: playersOff ? playersDisabledMessage : undefined,
		locale,
	}
	const gameAnalyticsKey = ["projects", projectId, "game-analytics"] as const
	const loading = useIsFetching({ queryKey: gameAnalyticsKey }) > 0
	const serverOptions = serverOptionsOf(servers)
	const compare = search.compare === true
	return (
		<div className="flex flex-col gap-4">
			<PageHeader title="Players">
				<OptionSelect
					id="players-server"
					aria-label="Server"
					value={search.server ?? allServers}
					options={serverOptions}
					onValueChange={(next) =>
						onSearchChange({ server: next === allServers ? undefined : next })
					}
				/>
			</PageHeader>
			<GamePageToolbar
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
			<Card>
				<CardHeader>
					<CardTitle>Activity</CardTitle>
				</CardHeader>
				<CardContent>
					<PlayerActivityChart
						section={section}
						previousRange={previousRange}
						compare={compare}
						onCompareChange={(next) => onSearchChange({ compare: next })}
					/>
				</CardContent>
			</Card>
			<div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
				<PlayersCard {...section} />
				<NewAndReturningCard {...section} />
				<SessionsCard {...section} />
				<PlaytimeCard {...section} />
				<RetentionCard {...section} />
			</div>
			<PlayerGeography section={section} />
		</div>
	)
}
