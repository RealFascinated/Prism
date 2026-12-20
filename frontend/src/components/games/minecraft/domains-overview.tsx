import { useQuery } from "@tanstack/react-query"
import { useMemo, useState } from "react"
import { GameQueryState } from "@/components/game-query-state"
import { Hint } from "@/components/hint"
import { TimeSeriesChart } from "@/components/time-series-chart"
import { Button } from "@/components/ui/button"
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
import { unattributedLabel } from "@/lib/game-values"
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
	unattributed: unattributedLabel,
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
 * A name as one line of text, the detail in parentheses.
 *
 * @param name the name and its detail
 */
function nameText(name: DomainName): string {
	return name.detail ? `${name.name} (${name.detail})` : name.name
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
	tableTitle = "Domains",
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
	const domainsByHost = useMemo(
		() =>
			new Map(
				(domainsQuery.data ?? []).flatMap((domain) =>
					domain.host ? [[domain.host, domain] as const] : []
				)
			),
		[domainsQuery.data]
	)

	const building = [trendQuery.data, tableQuery.data].some(
		(response) => response !== undefined && isDomainBuilding(response)
	)
	const lines =
		trendQuery.data && !building ? domainTrendLines(trendQuery.data) : []
	const previousLines = previousQuery.data
		? domainTrendLines(previousQuery.data)
		: []
	const timestamps = trendQuery.data?.timestamps ?? []
	const listedDomains = domainsQuery.data ?? []
	const listedByHost = new Map(
		listedDomains.map((domain) => [domain.host, domain] as const)
	)
	const hasNoDomains = domainsQuery.isSuccess && listedDomains.length === 0
	const rows =
		tableQuery.data && !building
			? withListedDomains(
					domainRowsOf(tableQuery.data, newPlayersByLabel(lines)),
					listedDomains
				)
			: []
	const nameOfRow = (row: DomainRow) =>
		domainNameOf(row.label, row.kind, domainsByHost.get(row.label))
	const sortedRows = sortDomainRows(
		rows,
		(row) => nameOfRow(row).name,
		sort.key,
		sort.direction
	)

	const nameOfLine = (line: DomainTrendLine) =>
		domainNameOf(line.label, line.kind, domainsByHost.get(line.label))
	const previousValuesOf = (line: DomainTrendLine) => {
		const previous = previousLines.find(
			(candidate) => candidate.label === line.label
		)
		return Array.from(
			{ length: timestamps.length },
			(_, bucket) => previous?.values[bucket] ?? null
		)
	}
	const chartLines = lines.flatMap((line) => {
		const name = nameText(nameOfLine(line))
		const current = { name, values: [...line.values] }
		return compare
			? [
					current,
					{ name: `${name} (previous period)`, values: previousValuesOf(line) },
				]
			: [current]
	})
	const instants = resolveAt(range, new Date(now))

	const toggleSort = (key: DomainSortKey) => {
		setSort((current) =>
			current.key === key
				? { key, direction: current.direction === "asc" ? "desc" : "asc" }
				: { key, direction: key === "name" ? "asc" : "desc" }
		)
	}
	const sortHeader = (key: DomainSortKey, text: string) => (
		<Button
			variant="ghost"
			size="sm"
			className="-mx-2 h-auto px-2 py-1"
			onClick={() => toggleSort(key)}
		>
			{text}
			{sort.key === key && (sort.direction === "asc" ? " ↑" : " ↓")}
		</Button>
	)

	const figure = (value: number | null) =>
		value === null ? "–" : formatValue(value, "number", 0, locale)

	if (hasNoDomains) {
		return (
			<ChartPanel size={chartSize}>
				<div className="flex h-full flex-col items-center justify-center gap-4 text-center">
					<p className="text-muted-foreground">
						{canEdit
							? "Add the domains players join through"
							: "No join domains are configured."}
					</p>
					{canEdit && onAdd !== undefined && (
						<Button onClick={() => onAdd()}>Add domain</Button>
					)}
				</div>
			</ChartPanel>
		)
	}

	return (
		<>
			<ChartPanel title="New players by domain" size={chartSize}>
				<GameQueryState
					layout="chart"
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
			</ChartPanel>

			<TablePanel
				title={tableTitle}
				action={
					canEdit && onAdd !== undefined ? (
						<Button size="sm" onClick={() => onAdd()}>
							Add domain
						</Button>
					) : undefined
				}
			>
				<GameQueryState
					layout="table"
					pending={tableQuery.isPending && !building}
					error={tableQuery.error}
					onRetry={() => void tableQuery.refetch()}
					empty={building || rows.length === 0}
					emptyMessage={
						building
							? processingMessage
							: "No players joined through a domain in this range."
					}
				>
					<Table className={panelTableClassName}>
						<TableHeader>
							<TableRow>
								<TableHead>{sortHeader("name", "Domain")}</TableHead>
								<TableHead className="text-right">
									{sortHeader("newPlayers", "New players")}
								</TableHead>
								<TableHead className="text-right">
									{sortHeader("retention", "Day 7 return")}
								</TableHead>
								{canEdit && (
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
								const unlisted = row.kind === "domain" && listed === undefined
								return (
									<TableRow key={row.label}>
										<TableCell>
											<span className="font-medium">{name.name}</span>
											{name.detail && (
												<span className="ml-2 text-xs text-muted-foreground">
													{name.detail}
												</span>
											)}
											{unlisted && (
												<span className="ml-2 text-xs text-muted-foreground">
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
										{canEdit && (
											<TableCell className="w-0 text-right whitespace-nowrap">
												{listed !== undefined && (
													<>
														<Button
															variant="ghost"
															size="sm"
															onClick={() => onEdit?.(listed.id)}
														>
															Edit
														</Button>
														<Button
															variant="ghost"
															size="sm"
															onClick={() => onRemove?.(listed.id)}
														>
															Remove
														</Button>
													</>
												)}
												{unlisted && (
													<Button
														variant="ghost"
														size="sm"
														onClick={() => onAdd?.(row.label)}
													>
														Add
													</Button>
												)}
											</TableCell>
										)}
									</TableRow>
								)
							})}
						</TableBody>
					</Table>
				</GameQueryState>
			</TablePanel>
		</>
	)
}
