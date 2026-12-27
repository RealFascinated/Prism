import { useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { GameQueryState } from "@/components/games/game-query-state"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { unattributedLabel, unknownLabel } from "@/lib/games/game-values"
import {
	domainDisplayNames,
	minecraftDomainsQuery,
} from "@/lib/queries/servers/domains"
import { groupLabelOf } from "@/lib/queries/players/players"
import {
	type RetentionRankingRow,
	retentionRankingQuery,
} from "@/lib/queries/players/retention-ranking"
import {
	BarList,
	CountryLabel,
	figure,
	processingMessage,
	ListPanel,
} from "@/components/games/minecraft/page-kit"
import {
	type PlayerSectionProps,
	sectionQueryState,
} from "@/components/games/minecraft/players/player-activity"
import { domainLabel } from "@/components/games/minecraft/network/network-rankings"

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
 * ranked. Rows with no country or domain appear after the named groups.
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
	const displayNames = domainDisplayNames(domains.data ?? [])
	const rows = query.data?.rows ?? []
	const building = query.data !== undefined && query.data.status !== "ok"
	const labelOf = (group: string) => {
		const groupLabel = groupLabelOf(group)
		const value =
			group === "" || groupLabel === unattributedLabel
				? unknownLabel
				: groupLabel
		if (dimension === "join_host") {
			return domainLabel(value, displayNames)
		}
		return <CountryLabel code={value} locale={section.locale} />
	}
	return (
		<ListPanel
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
				{...sectionQueryState(section, query)}
				disabledMessage={section.disabledMessage}
				notices={building ? [processingMessage] : []}
				empty={rows.length === 0}
				emptyMessage="No new players in this range."
			>
				<BarList
					header={[dimensionLabels[dimension], "Players", "Day 7"]}
					rows={rows.map((row) => ({
						key: row.group,
						label: (
							<span className="flex items-center gap-2">
								<span className="shrink-0 text-xs text-muted-foreground tabular-nums">
									{rankText(row)}
								</span>
								<span className="min-w-0 truncate">{labelOf(row.group)}</span>
							</span>
						),
						weight: row.cohort_size ?? null,
						cells: [
							figure(row.cohort_size ?? null, "number", 0, section.locale),
							figure(row.retention ?? null, "percent_unit", 1, section.locale),
						],
					}))}
				/>
			</GameQueryState>
		</ListPanel>
	)
}
