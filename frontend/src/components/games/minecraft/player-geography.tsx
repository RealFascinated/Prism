import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import {
	cohortTemplate,
	entrantGroups,
	groupLabelOf,
	missingGroups,
	orderedGroups,
	type PingFigure,
	pingRowsOf,
	pingStateOf,
	pingTemplate,
	playerQuery,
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

/**
 * Where the range's new players came from, grouped by platform: each group's players as a bar
 * behind its row. Countries are on the map card, and day 7 returns on the Retention ranking card.
 *
 * @param props.section the page's section props
 */
export function NewPlayerSources({ section }: { section: PlayerSectionProps }) {
	const query = useQuery({
		...playerQuery(
			section.projectId,
			cohortTemplate(section.serverId, "platform"),
			section.range
		),
		enabled: section.ready && section.disabledMessage === undefined,
		refetchInterval: section.refetchInterval,
	})
	const groups = query.data
		? orderedGroups(entrantGroups(query.data, "platform"))
		: []
	const labelOf = (group: string) =>
		missingGroups.has(group) ? groupLabelOf(group) : platformName(group)
	return (
		<ListPanel title="New players by platform" className="h-full">
			<GameQueryState
				pending={!section.ready || query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				disabledMessage={section.disabledMessage}
				empty={groups.length === 0}
				emptyMessage="No new players in this range."
			>
				<BarList
					header={["Platform", "Players"]}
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
