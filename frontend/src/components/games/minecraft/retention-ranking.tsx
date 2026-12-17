import { useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { GameQueryState } from "@/components/game-query-state"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { countryName } from "@/lib/game-values"
import { minecraftDomainsQuery } from "@/lib/queries/domains"
import {
	cohortTemplate,
	entrantGroups,
	groupLabelOf,
	otherGroup,
	playerQuery,
	unattributedGroup,
	unknownGroup,
} from "@/lib/queries/players"
import {
	type RankingStatus,
	rankRetention,
	retentionSampleFloor,
} from "@/lib/retention-ranking"
import { figure, panelTableClassName, TablePanel } from "./page-kit"
import type { PlayerSectionProps } from "./player-activity"
import { domainLabel } from "./network-rankings"

/** The acquisition groups the ranking compares: the first-touch country or join domain. */
type RankingDimension = "country" | "join_host"

const dimensionLabels: Record<RankingDimension, string> = {
	country: "Country",
	join_host: "Domain",
}

/** The groups that describe a missing value; they are labelled, never ranked. */
const missingGroups = new Set([unknownGroup, unattributedGroup, otherGroup])

/**
 * What the rank column shows for a row: its number when ranked, or why it has none.
 *
 * @param status the row's ranking status
 * @param rank the row's rank, set only when ranked
 */
function rankText(status: RankingStatus, rank: number | null): string {
	if (status === "ranked" && rank !== null) {
		return String(rank)
	}
	return status === "too_few" ? "Too few" : "–"
}

/**
 * Countries and join domains ranked by how many of their new players came back by day 7. Only
 * settled cohorts count, and a group under the sample floor is listed but not ranked. Unknown and
 * Unattributed rows stay in the table, after the named groups.
 *
 * @param props.section the page's section props
 */
export function RetentionRankingCard({
	section,
}: {
	section: PlayerSectionProps
}) {
	const [dimension, setDimension] = useState<RankingDimension>("country")
	const enabled = section.ready && section.disabledMessage === undefined
	const query = useQuery({
		...playerQuery(
			section.projectId,
			cohortTemplate(section.serverId, dimension),
			section.range
		),
		enabled,
		refetchInterval: section.refetchInterval,
	})
	const domains = useQuery({
		...minecraftDomainsQuery(section.projectId),
		enabled: enabled && dimension === "join_host",
	})
	const displayNames = new Map(
		(domains.data ?? [])
			.filter(
				(domain) =>
					domain.host !== undefined && domain.display_name !== undefined
			)
			.map((domain) => [domain.host as string, domain.display_name as string])
	)
	const rows = query.data
		? rankRetention(entrantGroups(query.data, dimension), retentionSampleFloor)
		: []
	const labelOf = (group: string) => {
		if (missingGroups.has(group)) {
			return groupLabelOf(group)
		}
		return dimension === "join_host"
			? domainLabel(group, displayNames)
			: countryName(group, section.locale)
	}
	return (
		<TablePanel
			title="Day 7 return by"
			action={
				<Tabs
					value={dimension}
					onValueChange={(next) => setDimension(next as RankingDimension)}
				>
					<TabsList>
						{Object.entries(dimensionLabels).map(([value, label]) => (
							<TabsTrigger key={value} value={value}>
								{label}
							</TabsTrigger>
						))}
					</TabsList>
				</Tabs>
			}
		>
			<GameQueryState
				layout="table"
				pending={!section.ready || query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				disabledMessage={section.disabledMessage}
				empty={rows.length === 0}
				emptyMessage="No new players in this range."
			>
				<Table className={panelTableClassName}>
					<caption className="sr-only">
						Day 7 return of new players, ranked by return rate
					</caption>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Rank</TableHead>
							<TableHead scope="col">{dimensionLabels[dimension]}</TableHead>
							<TableHead scope="col" className="text-right">
								Players
							</TableHead>
							<TableHead scope="col" className="text-right">
								Day 7
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => {
							const figureText =
								row.figure.state === "value"
									? figure(row.figure.value, "percent_unit", 1, section.locale)
									: row.figure.state === "pending"
										? "Pending"
										: "–"
							return (
								<TableRow key={row.group.group}>
									<TableCell className="text-muted-foreground tabular-nums">
										{rankText(row.status, row.rank)}
									</TableCell>
									<TableCell className="font-medium">
										{labelOf(row.group.group)}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{figure(row.group.cohortSize, "number", 0, section.locale)}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{figureText}
									</TableCell>
								</TableRow>
							)
						})}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}
