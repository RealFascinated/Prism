import { useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { GameQueryState } from "@/components/game-query-state"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import {
	cohortTemplate,
	type EntrantGroup,
	entrantGroups,
	groupLabelOf,
	otherGroup,
	playerQuery,
	retentionFigure,
	unattributedGroup,
	unknownGroup,
} from "@/lib/queries/players"
import type { PlayerSectionProps } from "./player-activity"
import { countryName, platformName } from "@/lib/game-values"
import { BarList, figure, ListPanel } from "./page-kit"

/** The groups that describe a missing value; they always sort after the named groups. */
const missingGroups = new Set([unknownGroup, unattributedGroup, otherGroup])

/**
 * The groups in display order: the largest cohort first, with missing values last.
 *
 * @param groups the groups of an acquisition answer
 */
function orderedGroups(groups: readonly EntrantGroup[]): EntrantGroup[] {
	return [...groups].sort((first, second) => {
		const firstMissing = missingGroups.has(first.group) ? 1 : 0
		const secondMissing = missingGroups.has(second.group) ? 1 : 0
		if (firstMissing !== secondMissing) {
			return firstMissing - secondMissing
		}
		return (second.cohortSize ?? 0) - (first.cohortSize ?? 0)
	})
}

/** The first-touch dimensions the panel can group new players by. */
type SourceDimension = "country" | "platform"

const dimensionLabels: Record<SourceDimension, string> = {
	country: "Country",
	platform: "Platform",
}

/**
 * Where the range's new players came from, grouped by country or platform: each group's players
 * as a bar behind its row, and their day 7 return.
 *
 * @param props.section the page's section props
 */
export function NewPlayerSources({ section }: { section: PlayerSectionProps }) {
	const [dimension, setDimension] = useState<SourceDimension>("country")
	const query = useQuery({
		...playerQuery(
			section.projectId,
			cohortTemplate(section.serverId, dimension),
			section.range
		),
		enabled: section.ready && section.disabledMessage === undefined,
		refetchInterval: section.refetchInterval,
	})
	const groups = query.data
		? orderedGroups(entrantGroups(query.data, dimension))
		: []
	const labelOf = (group: string) => {
		if (missingGroups.has(group)) {
			return groupLabelOf(group)
		}
		return dimension === "platform"
			? platformName(group)
			: countryName(group, section.locale)
	}
	const returnText = (group: EntrantGroup) => {
		const retention = retentionFigure(group)
		if (retention.state === "value") {
			return figure(retention.value, "percent_unit", 0, section.locale)
		}
		return retention.state === "pending" ? "Pending" : "–"
	}
	return (
		<ListPanel
			title="New players by"
			className="h-full"
			action={
				<Tabs
					value={dimension}
					onValueChange={(next) => setDimension(next as SourceDimension)}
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
				pending={!section.ready || query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				disabledMessage={section.disabledMessage}
				empty={groups.length === 0}
				emptyMessage="No new players in this range."
			>
				<BarList
					header={[dimensionLabels[dimension], "Players", "Day 7"]}
					rows={groups.map((group) => ({
						key: group.group,
						label: labelOf(group.group),
						weight: group.cohortSize,
						cells: [
							group.cohortSize === null
								? "Pending"
								: figure(group.cohortSize, "number", 0, section.locale),
							returnText(group),
						],
					}))}
				/>
			</GameQueryState>
		</ListPanel>
	)
}
