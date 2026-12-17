import { useQuery } from "@tanstack/react-query"
import { useMemo, useState } from "react"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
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
import { formatValue } from "@/lib/formats"
import { unattributedLabel } from "@/lib/game-values"
import type { PackPageProps } from "@/lib/pack-pages"
import {
	type DomainRow,
	type DomainRowKind,
	type DomainSortKey,
	type DomainTrendLine,
	domainRowsOf,
	domainTableQuery,
	domainTrendLines,
	domainTrendQuery,
	isDomainBuilding,
	newPlayersByLabel,
	retentionStatusOf,
	sortDomainRows,
} from "@/lib/queries/domain-analytics"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import {
	type MinecraftDomain,
	minecraftDomainsQuery,
} from "@/lib/queries/domains"
import { resolveAt } from "@/lib/queries/server-analytics"
import { minecraftServersQuery } from "@/lib/queries/servers"
import { shiftTimeRange } from "@/lib/time-range"
import { DomainLabelDialog } from "./domain-label-dialog"
import {
	ChartPanel,
	PageColumn,
	panelTableClassName,
	TablePanel,
	processingMessage,
} from "./page-kit"
import { allServers, serverOptionsOf } from "./players-page"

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

/**
 * The Domains page: new players per join domain over the range, and each domain's day 7 return.
 * Figures are network-wide, narrowed to one server when the URL names it. Unknown figures show as a
 * dash, and a domain whose day 7 has not settled shows as pending.
 *
 * @param props the project, the page range and URL state from the route
 */
export function DomainsPage({
	projectId,
	now,
	search,
	onSearchChange,
	canEditSettings,
}: PackPageProps) {
	const locale = useLocale()
	const range = resolveGameRange(search, now)
	const refreshInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const [sort, setSort] = useState<DomainSort>({
		key: "newPlayers",
		direction: "desc",
	})
	const [labelHost, setLabelHost] = useState<string | null>(null)

	const trendQuery = useQuery({
		...domainTrendQuery(projectId, range, search.server),
		refetchInterval: refreshInterval,
	})
	const tableQuery = useQuery({
		...domainTableQuery(projectId, range, search.server),
		refetchInterval: refreshInterval,
	})
	const previousQuery = useQuery({
		...domainTrendQuery(projectId, previousRange ?? range, search.server),
		enabled: compare && previousRange !== null,
	})
	const domainsQuery = useQuery(minecraftDomainsQuery(projectId))
	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const serverOptions = serverOptionsOf([
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	])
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
	const rows =
		tableQuery.data && !building
			? domainRowsOf(tableQuery.data, newPlayersByLabel(lines))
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

	const refreshAll = () => {
		for (const query of [trendQuery, tableQuery, previousQuery, domainsQuery]) {
			void query.refetch()
		}
	}
	const anyFetching = [
		trendQuery,
		tableQuery,
		previousQuery,
		domainsQuery,
	].some((query) => query.isFetching)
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
	const retentionText = (row: DomainRow) => {
		const status = retentionStatusOf(row)
		if (status === "pending") {
			return "Pending"
		}
		return status === "value" && row.retention !== null
			? formatValue(row.retention, "percent_unit", 1, locale)
			: "–"
	}
	const labelColumn = canEditSettings

	return (
		<PageColumn>
			<GamePageToolbar
				title="Domains"
				filters={
					<OptionSelect
						id="domains-server"
						aria-label="Server"
						value={search.server ?? allServers}
						options={serverOptions}
						onValueChange={(next) =>
							onSearchChange({ server: next === allServers ? undefined : next })
						}
					/>
				}
				comparable
				search={search}
				now={now}
				loading={anyFetching}
				onRefresh={refreshAll}
				onSearchChange={onSearchChange}
			/>

			<ChartPanel title="New players by domain" size="main">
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
						legend="top"
						format={{ id: "number", decimals: 0 }}
						locale={locale}
					/>
				</GameQueryState>
			</ChartPanel>

			<TablePanel title="Domains">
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
									{sortHeader("eligible", "Eligible")}
								</TableHead>
								<TableHead className="text-right">
									{sortHeader("returned", "Returned")}
								</TableHead>
								<TableHead className="text-right">
									{sortHeader("retention", "Day 7 return")}
								</TableHead>
								{labelColumn && (
									<TableHead>
										<span className="sr-only">Label</span>
									</TableHead>
								)}
							</TableRow>
						</TableHeader>
						<TableBody>
							{sortedRows.map((row) => {
								const name = nameOfRow(row)
								return (
									<TableRow key={row.label}>
										<TableCell>
											<span className="font-medium">{name.name}</span>
											{name.detail && (
												<span className="ml-2 text-xs text-muted-foreground">
													{name.detail}
												</span>
											)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(row.newPlayers)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(row.eligible)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(row.returned)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{retentionText(row)}
										</TableCell>
										{labelColumn && (
											<TableCell className="w-0 text-right">
												{row.kind === "domain" && (
													<Button
														variant="ghost"
														size="sm"
														onClick={() => setLabelHost(row.label)}
													>
														{domainsByHost.has(row.label)
															? "Edit label"
															: "Add label"}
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

			{labelHost !== null && (
				<DomainLabelDialog
					key={labelHost}
					projectId={projectId}
					host={labelHost}
					domain={domainsByHost.get(labelHost)}
					onOpenChange={(open) => {
						if (!open) {
							setLabelHost(null)
						}
					}}
				/>
			)}
		</PageColumn>
	)
}
