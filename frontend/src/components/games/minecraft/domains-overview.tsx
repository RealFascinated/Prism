import { useQuery } from "@tanstack/react-query"
import { ArrowDownIcon, ArrowUpIcon } from "lucide-react"
import { useState } from "react"
import { GameQueryState } from "@/components/game-query-state"
import { Hint } from "@/components/hint"
import { RowMenu } from "@/components/row-menu"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { Button } from "@/components/ui/button"
import {
	DropdownMenuItem,
	DropdownMenuSeparator,
} from "@/components/ui/dropdown-menu"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { withListedDomains } from "@/lib/domain-form"
import { formatValue } from "@/lib/formats"
import { unknownLabel } from "@/lib/game-values"
import {
	type DomainRow,
	type DomainRowKind,
	type DomainSortKey,
	type DomainTrendLine,
	domainRetentionText,
	domainRowsOf,
	domainTableQuery,
	domainTrendLines,
	domainTrendQuery,
	isDomainBuilding,
	newPlayersByLabel,
	sortDomainRows,
} from "@/lib/queries/domain-analytics"
import {
	type MinecraftDomain,
	minecraftDomainsQuery,
} from "@/lib/queries/domains"
import { resolveAt } from "@/lib/queries/server-analytics"
import type { TimeRange } from "@/lib/time-range"
import {
	ChartPanel,
	TablePanel,
	panelTableClassName,
	processingMessage,
} from "./page-kit"

/** The name a row shows, and the detail beside it: the raw host when the domain has a name. */
type DomainName = {
	name: string
	detail?: string
}

/** The sort the table is in; a click on the same column flips its direction. */
type DomainSort = {
	key: DomainSortKey
	direction: "asc" | "desc"
}

/** Unfilled group names, shown in place of a host. */
const reservedNames: Partial<Record<DomainRowKind, string>> = {
	unattributed: unknownLabel,
	unknown: unknownLabel,
	other: "Other domains",
	incomplete: "Incomplete",
}

/**
 * The name of a row: the registered display name with the host beside it, or the raw host when no
 * name is registered.
 *
 * @param label the group label the answer reports
 * @param kind the row's kind
 * @param domain the domain registered for the host, if any
 */
function domainNameOf(
	label: string,
	kind: DomainRowKind,
	domain: MinecraftDomain | undefined
): DomainName {
	const reserved = reservedNames[kind]
	if (reserved !== undefined) {
		return { name: reserved }
	}
	if (domain?.display_name) {
		return { name: domain.display_name, detail: label }
	}
	return { name: label }
}

/**
 * Combines missing-domain groups in the chart to match the table's Unknown row.
 *
 * @param lines the reported trend lines
 * @return trend lines with a single series for players without a known join domain
 */
function combineUnknownLines(lines: DomainTrendLine[]): DomainTrendLine[] {
	const unknown = lines.filter(
		(line) => line.kind === "unattributed" || line.kind === "unknown"
	)
	if (unknown.length === 0) {
		return lines
	}
	const bucketCount = Math.max(...unknown.map((line) => line.values.length))
	const values = Array.from({ length: bucketCount }, (_, bucket) => {
		const counts = unknown.flatMap((line) => line.values[bucket] ?? [])
		return counts.length
			? counts.reduce((total, count) => total + count, 0)
			: null
	})
	return [
		{ label: unknownLabel, kind: "unknown", values },
		...lines.filter(
			(line) => line.kind !== "unattributed" && line.kind !== "unknown"
		),
	]
}

export type DomainsOverviewProps = {
	projectId: string
	now: number
	range: TimeRange
	previousRange: TimeRange | null
	serverId: string | undefined
	compare: boolean
	refetchInterval: number | false
	locale: string
	/** Whether the viewer may add, edit and remove domains. */
	canEdit?: boolean
	onAdd?: (host?: string) => void
	onEdit?: (domainId: string) => void
	onRemove?: (domainId: string) => void
	tableTitle?: string
	chartSize?: "main" | "default"
}

/**
 * The domain stats overview: new players per join domain over the range, plus the per-domain
 * table with new players and day 7 return. Without editing access the table is read-only and
 * omits the actions column; all figures are network-wide, narrowed to one server when set.
 *
 * @param props the page scope, refresh state and optional editing actions
 */
export function DomainsOverview({
	projectId,
	now,
	range,
	previousRange,
	serverId,
	compare,
	refetchInterval,
	locale,
	canEdit = false,
	onAdd,
	onEdit,
	onRemove,
	tableTitle = "Domain stats",
	chartSize = "main",
}: DomainsOverviewProps) {
	const [sort, setSort] = useState<DomainSort>({
		key: "newPlayers",
		direction: "desc",
	})
	const trendQuery = useQuery({
		...domainTrendQuery(projectId, range, serverId),
		refetchInterval,
	})
	const tableQuery = useQuery({
		...domainTableQuery(projectId, range, serverId),
		refetchInterval,
	})
	const previousQuery = useQuery({
		...domainTrendQuery(projectId, previousRange ?? range, serverId),
		enabled: compare && previousRange !== null,
	})
	const domainsQuery = useQuery(minecraftDomainsQuery(projectId))

	const building = [trendQuery.data, tableQuery.data].some(
		(response) => response !== undefined && isDomainBuilding(response)
	)
	const lines =
		trendQuery.data && !building ? domainTrendLines(trendQuery.data) : []
	const comparing = compare && previousRange !== null
	const previousLines =
		comparing && previousQuery.data
			? combineUnknownLines(domainTrendLines(previousQuery.data))
			: []
	const timestamps = trendQuery.data?.timestamps ?? []
	const listedDomains = domainsQuery.data ?? []
	const listedByHost = new Map(
		listedDomains.map((domain) => [domain.host, domain] as const)
	)
	const hasNoDomains = domainsQuery.isSuccess && listedDomains.length === 0
	const canManageDomains = canEdit && domainsQuery.isSuccess
	const rows =
		tableQuery.data && !building
			? withListedDomains(
					domainRowsOf(tableQuery.data, newPlayersByLabel(lines)),
					listedDomains
				)
			: []
	const nameOfRow = (row: DomainRow) =>
		domainNameOf(row.label, row.kind, listedByHost.get(row.label))
	const sortedRows = sortDomainRows(
		rows,
		(row) => nameOfRow(row).name,
		sort.key,
		sort.direction
	)

	const nameOfLine = (line: DomainTrendLine) =>
		domainNameOf(line.label, line.kind, listedByHost.get(line.label))
	const chartLines = combineUnknownLines(lines).flatMap((line) => {
		const name = nameOfLine(line).name
		const current = { name, values: [...line.values] }
		const previous = previousLines.find(
			(candidate) => candidate.label === line.label
		)
		if (previous === undefined) {
			return [current]
		}
		return [
			current,
			{
				name: `${name} (previous period)`,
				previousOf: name,
				values: Array.from(
					{ length: timestamps.length },
					(_, bucket) => previous.values[bucket] ?? null
				),
			},
		]
	})
	const instants = resolveAt(range, new Date(now))

	const toggleSort = (key: DomainSortKey) => {
		setSort((current) =>
			current.key === key
				? { key, direction: current.direction === "asc" ? "desc" : "asc" }
				: { key, direction: key === "name" ? "asc" : "desc" }
		)
	}
	const sortHeader = (key: DomainSortKey, text: string) => {
		const active = sort.key === key
		const SortIcon = sort.direction === "asc" ? ArrowUpIcon : ArrowDownIcon
		return (
			<TableHead
				scope="col"
				className={key === "name" ? undefined : "text-right"}
				aria-sort={
					active
						? sort.direction === "asc"
							? "ascending"
							: "descending"
						: undefined
				}
			>
				<button
					type="button"
					className="inline-flex items-center gap-1 hover:text-foreground focus-visible:outline-ring max-md:min-h-10"
					onClick={() => toggleSort(key)}
				>
					{text}
					{active && <SortIcon aria-hidden className="size-3" />}
				</button>
			</TableHead>
		)
	}

	const figure = (value: number | null) =>
		value === null ? "–" : formatValue(value, "number", 0, locale)

	const showChart = !(
		hasNoDomains &&
		trendQuery.isSuccess &&
		tableQuery.isSuccess &&
		!building &&
		lines.length === 0 &&
		rows.length === 0 &&
		!comparing
	)

	return (
		<>
			{showChart && (
				<ChartPanel title="New players by domain" size={chartSize}>
					<div className="flex h-full flex-col gap-2">
						{comparing && previousQuery.isError && (
							<GameQueryState
								pending={false}
								error={previousQuery.error}
								errorMessage="Could not load the previous period."
								onRetry={() => void previousQuery.refetch()}
								empty={false}
							>
								{null}
							</GameQueryState>
						)}
						<GameQueryState
							layout="chart"
							className="min-h-0 flex-1"
							pending={trendQuery.isPending && !building}
							error={trendQuery.error}
							onRetry={() => void trendQuery.refetch()}
							empty={building || lines.length === 0}
							emptyMessage={
								building
									? processingMessage
									: "No players joined through a domain in this range."
							}
						>
							<TimeSeriesChart
								className="h-full w-full"
								timestamps={[...timestamps]}
								bucketSeconds={86400}
								from={Math.floor(instants.from.getTime() / 1000)}
								to={Math.floor(instants.to.getTime() / 1000)}
								series={chartLines}
								areaFill="flat"
								yAxis={{ min: 0 }}
								legend="top"
								format={{ id: "number", decimals: 0 }}
								locale={locale}
							/>
						</GameQueryState>
					</div>
				</ChartPanel>
			)}

			<TablePanel
				title={tableTitle}
				action={
					canManageDomains && onAdd !== undefined ? (
						<Button size="sm" onClick={() => onAdd()}>
							Add domain
						</Button>
					) : undefined
				}
			>
				{(domainsQuery.isPending || domainsQuery.isError) && (
					<GameQueryState
						layout="table"
						pending={domainsQuery.isPending}
						error={domainsQuery.error}
						errorMessage="Could not load the domain list."
						onRetry={() => void domainsQuery.refetch()}
						empty={false}
					>
						{null}
					</GameQueryState>
				)}
				{(domainsQuery.isSuccess || tableQuery.isError || rows.length > 0) && (
					<GameQueryState
						layout="table"
						pending={tableQuery.isPending && !building}
						error={tableQuery.error}
						onRetry={() => void tableQuery.refetch()}
						empty={building || rows.length === 0}
						emptyMessage={
							building
								? processingMessage
								: hasNoDomains
									? "No join domains are configured."
									: "No players joined through a domain in this range."
						}
					>
						<Table className={panelTableClassName}>
							<TableHeader>
								<TableRow>
									{sortHeader("name", "Domain")}
									{sortHeader("newPlayers", "New players")}
									{sortHeader("retention", "Day 7 return")}
									{canManageDomains && (
										<TableHead>
											<span className="sr-only">Actions</span>
										</TableHead>
									)}
								</TableRow>
							</TableHeader>
							<TableBody>
								{sortedRows.map((row) => {
									const name = nameOfRow(row)
									const listed =
										row.kind === "domain"
											? listedByHost.get(row.label)
											: undefined
									const unlisted =
										domainsQuery.isSuccess &&
										row.kind === "domain" &&
										listed === undefined
									return (
										<TableRow key={row.label}>
											<TableCell className="whitespace-normal">
												<span className="font-medium">{name.name}</span>
												{name.detail && (
													<span className="text-xs text-muted-foreground max-md:block md:ml-2">
														{name.detail}
													</span>
												)}
												{unlisted && (
													<span className="text-xs text-muted-foreground max-md:block md:ml-2">
														Not listed
													</span>
												)}
											</TableCell>
											<TableCell className="text-right tabular-nums">
												{figure(row.newPlayers)}
											</TableCell>
											<TableCell className="text-right tabular-nums">
												{row.retention === null ? (
													<span>{domainRetentionText(row, locale)}</span>
												) : (
													<Hint
														content={`${figure(row.returned)} of ${figure(row.eligible)} returned`}
													>
														<span>{domainRetentionText(row, locale)}</span>
													</Hint>
												)}
											</TableCell>
											{canManageDomains && (
												<TableCell className="w-0 text-right">
													{(listed !== undefined || unlisted) && (
														<RowMenu label={`Actions for ${name.name}`}>
															{listed !== undefined && (
																<>
																	<DropdownMenuItem
																		onClick={() => onEdit?.(listed.id)}
																	>
																		Edit
																	</DropdownMenuItem>
																	<DropdownMenuSeparator />
																	<DropdownMenuItem
																		variant="destructive"
																		onClick={() => onRemove?.(listed.id)}
																	>
																		Remove
																	</DropdownMenuItem>
																</>
															)}
															{unlisted && (
																<DropdownMenuItem
																	onClick={() => onAdd?.(row.label)}
																>
																	Add
																</DropdownMenuItem>
															)}
														</RowMenu>
													)}
												</TableCell>
											)}
										</TableRow>
									)
								})}
							</TableBody>
						</Table>
					</GameQueryState>
				)}
			</TablePanel>
		</>
	)
}
