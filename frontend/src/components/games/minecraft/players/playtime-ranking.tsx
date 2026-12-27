import { cn } from "cn"
import { entityNameLinkClassName } from "@/components/games/minecraft/servers/servers-table"
import { PlayerHead } from "@/components/games/minecraft/players/player-head"
import { useQuery } from "@tanstack/react-query"
import { Link, useParams } from "@tanstack/react-router"
import { GameQueryState } from "@/components/games/game-query-state"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { playtimeRankingQuery } from "@/lib/queries/players/playtime-ranking"
import {
	figure,
	panelTableClassName,
	processingMessage,
	TablePanel,
} from "@/components/games/minecraft/page-kit"
import {
	type PlayerSectionProps,
	sectionQueryState,
} from "@/components/games/minecraft/players/player-activity"

/**
 * The players ranked by connected time over the page range, longest first. Each row links to the
 * player's profile and shows the name from the player's newest snapshot, or the id when it has none.
 * A ranking the data cannot give yet shows the processing message and no rows.
 *
 * @param props.section the page's section props
 */
export function PlaytimeRankingCard({
	section,
}: {
	section: PlayerSectionProps
}) {
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const enabled = section.ready && section.disabledMessage === undefined
	const query = useQuery({
		...playtimeRankingQuery(section.projectId, section.range, section.serverId),
		enabled,
		refetchInterval: section.refetchInterval,
	})
	const rows = query.data?.rows ?? []
	const building = query.data !== undefined && query.data.status !== "ok"
	return (
		<TablePanel title="Playtime ranking">
			<GameQueryState
				layout="table"
				{...sectionQueryState(section, query)}
				disabledMessage={section.disabledMessage}
				empty={rows.length === 0}
				emptyMessage="No players in this range."
				notices={building ? [processingMessage] : []}
			>
				<Table className={panelTableClassName}>
					<caption className="sr-only">
						Players ranked by connected time
					</caption>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Rank</TableHead>
							<TableHead scope="col">Player</TableHead>
							<TableHead scope="col" className="text-right">
								Sessions
							</TableHead>
							<TableHead scope="col" className="text-right">
								Connected
							</TableHead>
							<TableHead scope="col" className="text-right">
								Active
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row, index) => (
							<TableRow key={row.actor_id}>
								<TableCell>{index + 1}</TableCell>
								<TableCell>
									<Link
										className={cn(
											"inline-flex max-w-full items-center gap-2 align-middle",
											entityNameLinkClassName
										)}
										to="/$orgSlug/$projectSlug/players/$actorId"
										search={section.range}
										params={{
											orgSlug,
											projectSlug,
											actorId: row.actor_id,
										}}
									>
										<PlayerHead actorId={row.actor_id} className="size-6" />
										<span className="max-w-48 truncate" title={row.actor_id}>
											{row.name ?? row.actor_id}
										</span>
									</Link>
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.sessions, "number", 0, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.connected_ms, "duration_ms", 0, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(
										row.active_ms ?? null,
										"duration_ms",
										0,
										section.locale
									)}
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}
