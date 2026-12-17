import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { formatValue } from "@/lib/formats"
import {
	cohortTemplate,
	type EntrantGroup,
	entrantGroups,
	groupLabelOf,
	isEntryUnobserved,
	otherGroup,
	playerQuery,
	retentionFigure,
	unattributedGroup,
	unknownGroup,
} from "@/lib/queries/players"
import type { PlayerSectionProps } from "./player-activity"

/** Labels of the platform values the acquisition answer reports. */
const platformLabels: Record<string, string> = {
	java: "Java",
	bedrock: "Bedrock",
}

/** The groups that describe a missing value; they always sort after the named groups. */
const missingGroups = new Set([unknownGroup, unattributedGroup, otherGroup])

/**
 * The name of a country code, in the page locale. A code the browser cannot name shows as sent.
 *
 * @param code the ISO 3166 alpha-2 code of the country
 * @param locale the page locale
 */
export function countryName(code: string, locale: string): string {
	try {
		return new Intl.DisplayNames([locale], { type: "region" }).of(code) ?? code
	} catch {
		return code
	}
}

/**
 * The label of a platform group: its name, or the group label for a missing value.
 *
 * @param group the group as the answer names it
 */
export function platformLabel(group: string): string {
	return platformLabels[group] ?? groupLabelOf(group)
}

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

/**
 * One entrant card: the players who first entered in the range, grouped by an acquisition
 * dimension, with their day 7 return. Without the entry reporter every group is unknown, so the
 * card names the plugin that provides the value instead.
 *
 * @param props.section the page's section props
 * @param props.dimension the first-touch dimension the groups come from
 * @param props.title the card title
 * @param props.groupName the header of the first column
 * @param props.labelOf the text of a group row
 */
function EntrantCard({
	section,
	dimension,
	title,
	groupName,
	labelOf,
}: {
	section: PlayerSectionProps
	dimension: string
	title: string
	groupName: string
	labelOf: (group: string) => string
}) {
	const query = useQuery({
		...playerQuery(
			section.projectId,
			cohortTemplate(section.serverId, dimension),
			section.range
		),
		enabled: section.ready && section.disabledMessage === undefined,
		refetchInterval: section.refetchInterval,
	})
	const response = query.data
	const groups = response ? entrantGroups(response, dimension) : []
	const unobserved = isEntryUnobserved(groups)
	return (
		<Card>
			<CardHeader>
				<CardTitle>{title}</CardTitle>
			</CardHeader>
			<CardContent>
				<GameQueryState
					pending={!section.ready || query.isPending}
					error={query.error}
					onRetry={() => void query.refetch()}
					disabledMessage={section.disabledMessage}
					unavailablePlugin={unobserved ? "Velocity" : undefined}
					empty={groups.length === 0}
				>
					<Table>
						<TableHeader>
							<TableRow>
								<TableHead>{groupName}</TableHead>
								<TableHead className="text-right">Players</TableHead>
								<TableHead className="text-right">Back by day 7</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{orderedGroups(groups).map((group) => {
								const retention = retentionFigure(group)
								return (
									<TableRow key={group.group}>
										<TableCell>{labelOf(group.group)}</TableCell>
										<TableCell className="text-right tabular-nums">
											{group.cohortSize === null
												? "–"
												: formatValue(group.cohortSize, "number", 0, section.locale)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{retention.state === "value"
												? formatValue(retention.value, "percent_unit", 1, section.locale)
												: retention.state === "pending"
													? "Pending"
													: "–"}
										</TableCell>
									</TableRow>
								)
							})}
						</TableBody>
					</Table>
				</GameQueryState>
			</CardContent>
		</Card>
	)
}

/**
 * The geography and platform cards of the Players page: where entrants came from and the device
 * they joined on, each with its day 7 return.
 *
 * @param props.section the page's section props
 */
export function PlayerGeography({ section }: { section: PlayerSectionProps }) {
	return (
		<div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
			<EntrantCard
				section={section}
				dimension="country"
				title="Countries"
				groupName="Country"
				labelOf={(group) =>
					missingGroups.has(group)
						? groupLabelOf(group)
						: countryName(group, section.locale)
				}
			/>
			<EntrantCard
				section={section}
				dimension="continent"
				title="Continents"
				groupName="Continent"
				labelOf={groupLabelOf}
			/>
			<EntrantCard
				section={section}
				dimension="platform"
				title="Platform"
				groupName="Platform"
				labelOf={platformLabel}
			/>
		</div>
	)
}
