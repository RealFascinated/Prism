import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/games/game-query-state"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import type { TimeRange } from "@/lib/format/time-range"
import {
	comparisonRowsOf,
	comparisonStateOf,
	voterComparisonQuery,
} from "@/lib/queries/servers/votes"
import {
	figure,
	panelTableClassName,
	processingMessage,
	TablePanel,
} from "@/components/games/minecraft/page-kit"

type VoteComparisonCardProps = {
	projectId: string
	range: TimeRange
	serverId: string | undefined
	site: string | undefined
	refetchInterval: number | false
	locale: string
}

/**
 * The day 7 return and seven-day playtime of players who voted on the latest mature day compared
 * with those who did not. Each group under the sample floor keeps its size and shows no figures.
 *
 * @param props the page scope, refresh state and locale
 */
export function VoteComparisonCard({
	projectId,
	range,
	serverId,
	site,
	refetchInterval,
	locale,
}: VoteComparisonCardProps) {
	const query = useQuery({
		...voterComparisonQuery(projectId, range, serverId, site),
		refetchInterval,
	})
	const comparison = query.data?.segment_comparison
	const state =
		comparison === undefined ? "empty" : comparisonStateOf(comparison)
	const rows = comparison === undefined ? [] : comparisonRowsOf(comparison)
	const emptyMessage =
		state === "immature"
			? "The latest outcome day has not finished yet."
			: state === "processing"
				? processingMessage
				: "No active players on this day."
	return (
		<TablePanel title="Day 7 return" className="h-full">
			<GameQueryState
				layout="table"
				pending={query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				empty={state !== "ready" || rows.length === 0}
				emptyMessage={emptyMessage}
			>
				<Table className={panelTableClassName}>
					<caption className="sr-only">
						Day 7 return and playtime of voters and non-voters
					</caption>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Group</TableHead>
							<TableHead scope="col" className="text-right">
								Players
							</TableHead>
							<TableHead scope="col" className="text-right">
								Return
							</TableHead>
							<TableHead scope="col" className="text-right">
								Playtime
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.key}>
								<TableCell className="font-medium">{row.label}</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.size, "number", 0, locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{row.suppressed
										? "Too few"
										: figure(row.returnRate, "percent_unit", 1, locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{row.suppressed
										? "Too few"
										: figure(row.meanConnectedMs, "duration_ms", 0, locale)}
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}
