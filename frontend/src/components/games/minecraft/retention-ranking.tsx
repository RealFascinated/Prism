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
import { groupLabelOf, missingGroups } from "@/lib/queries/players"
import {
	type RetentionRankingRow,
	retentionRankingQuery,
} from "@/lib/queries/retention-ranking"
import {
	figure,
	panelTableClassName,
	processingMessage,
	TablePanel,
} from "./page-kit"
import type { PlayerSectionProps } from "./player-activity"
import { domainLabel } from "./network-rankings"

/** The acquisition groups the ranking compares: the first-touch country or join domain. */
type RankingDimension = "country" | "join_host"

const dimensionLabels: Record<RankingDimension, string> = {
	country: "Country",
	join_host: "Domain",
}

/**
 * What the rank column shows for a row: its number when ranked, or why it has none.
 *
 * @param row the server-ranked row
 */
function rankText(row: RetentionRankingRow): string {
	if (row.status === "ranked" && row.rank !== undefined) {
		return String(row.rank)
	}
	return row.status === "too_few" ? "Too few" : "–"
}

/**
 * Countries and join domains ranked by how many of their new players came back by day 7. The
 * server applies the sample floor, ordering and limit; rows under the floor are listed but not
 * ranked. Unknown and Unattributed rows stay in the table, after the named groups.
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
		...retentionRankingQuery(
			section.projectId,
			section.range,
			section.serverId,
			dimension
		),
		enabled,
		refetchInterval: section.refetchInterval,
	})
	const domains = useQuery({
		...minecraftDomainsQuery(section.projectId),
		enabled: enabled && dimension === "join_host",
	})
	const displayNames = new Map(
		(domains.data ?? []).flatMap((domain): [string, string][] =>
			domain.display_name === undefined
				? []
				: [[domain.host, domain.display_name]]
		)
	)
	const rows = query.data?.rows ?? []
	const building = query.data !== undefined && query.data.status !== "ok"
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
				notices={building ? [processingMessage] : []}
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
						{rows.map((row) => (
							<TableRow key={row.group}>
								<TableCell className="text-muted-foreground tabular-nums">
									{rankText(row)}
								</TableCell>
								<TableCell className="font-medium">
									{labelOf(row.group)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.cohort_size ?? null, "number", 0, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(
										row.retention ?? null,
										"percent_unit",
										1,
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
