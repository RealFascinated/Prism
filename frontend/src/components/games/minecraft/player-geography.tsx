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
import {
	cohortTemplate,
	type EntrantGroup,
	entrantGroups,
	groupLabelOf,
	otherGroup,
	type PingFigure,
	pingRowsOf,
	pingStateOf,
	pingTemplate,
	playerQuery,
	unattributedGroup,
	unknownGroup,
} from "@/lib/queries/players"
import type { PlayerSectionProps } from "./player-activity"
import { countryName, platformName } from "@/lib/game-values"
import {
	BarList,
	figure,
	ListPanel,
	panelTableClassName,
	processingMessage,
	TablePanel,
} from "./page-kit"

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
 * as a bar behind its row. Day 7 returns are ranked on the Retention ranking card.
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
					header={[dimensionLabels[dimension], "Players"]}
					rows={groups.map((group) => ({
						key: group.group,
						label: labelOf(group.group),
						weight: group.cohortSize,
						cells: [figure(group.cohortSize, "number", 0, section.locale)],
					}))}
				/>
			</GameQueryState>
		</ListPanel>
	)
}

/**
 * The median and 95th percentile of the sampled ping per country. A country under the sample floor
 * says so instead of showing a figure.
 *
 * @param props.section the page's section props
 */
export function PingByCountryCard({
	section,
}: {
	section: PlayerSectionProps
}) {
	const enabled = section.ready && section.disabledMessage === undefined
	const query = useQuery({
		...playerQuery(
			section.projectId,
			pingTemplate(section.serverId),
			section.range
		),
		enabled,
		refetchInterval: section.refetchInterval,
	})
	const sample = query.data?.sample
	const state = sample ? pingStateOf(sample) : "empty"
	const rows = sample ? pingRowsOf(sample.groups) : []
	return (
		<TablePanel title="Ping by country">
			<GameQueryState
				layout="table"
				pending={!section.ready || query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				disabledMessage={section.disabledMessage}
				notices={sample?.status === "partial" ? [processingMessage] : []}
				empty={state !== "ready"}
				emptyMessage={
					state === "processing"
						? processingMessage
						: "No ping samples in this range."
				}
			>
				<Table className={panelTableClassName}>
					<caption className="sr-only">
						Sampled ping of players by country
					</caption>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Country</TableHead>
							<TableHead scope="col" className="text-right">
								Players
							</TableHead>
							<TableHead scope="col" className="text-right">
								Samples
							</TableHead>
							<TableHead scope="col" className="text-right">
								Median ping
							</TableHead>
							<TableHead scope="col" className="text-right">
								95th percentile
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.value ?? "unknown"}>
								<TableCell className="font-medium">
									{row.value === null
										? "Unknown"
										: countryName(row.value, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.actors, "number", 0, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.samples, "number", 0, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{pingCellText(row.figure, "median", section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{pingCellText(row.figure, "p95", section.locale)}
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}

/**
 * The text of one ping cell: its figure in milliseconds, or why there is none.
 *
 * @param figure the row's ping figure
 * @param which the percentile the cell shows
 * @param locale the page locale
 */
function pingCellText(
	figureOf: PingFigure,
	which: "median" | "p95",
	locale: string
): string {
	if (figureOf.state === "value") {
		return figure(
			which === "median" ? figureOf.median : figureOf.p95,
			"milliseconds",
			0,
			locale
		)
	}
	return figureOf.state === "too_few" ? "Too few" : "–"
}
