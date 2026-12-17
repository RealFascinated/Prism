import { useQuery } from "@tanstack/react-query"
import { useMemo, useState } from "react"
import { CompareToggle } from "@/components/compare-toggle"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
import { PageHeader } from "@/components/page-header"
import { type RowDetail, RowDrawer } from "@/components/row-drawer"
import { type SummaryRow, SummaryTable } from "@/components/summary-table"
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
import { summarizeSeries, unattributedLabel } from "@/lib/game-values"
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
import { shiftTimeRange } from "@/lib/time-range"
import { DomainLabelDialog } from "./domain-label-dialog"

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
	const [openLabel, setOpenLabel] = useState<string | null>(null)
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
	const openRow = rows.find((row) => row.label === openLabel)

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
	const summaryRows: SummaryRow[] = lines.map((line) => ({
		label: nameText(nameOfLine(line)),
		summary: summarizeSeries(line.values, previousValuesOf(line)),
	}))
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

	const notices = [
		...(rows.some((row) => row.immature > 0)
			? ["Players who entered in the last seven days are pending day 7."]
			: []),
		...(rows.some((row) => row.kind === "incomplete")
			? ["Some entries are still arriving, so their counts may rise."]
			: []),
	]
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
	const detailsOf = (row: DomainRow): RowDetail[] => {
		const domain = domainsByHost.get(row.label)
		return [
			{
				label: "Host",
				value: row.kind === "domain" ? row.label : nameOfRow(row).name,
			},
			{ label: "Name", value: domain?.display_name || "–" },
			{ label: "Notes", value: domain?.notes || "–" },
			{ label: "New players", value: figure(row.newPlayers) },
			{ label: "Eligible", value: figure(row.eligible) },
			{ label: "Returned on day 7", value: figure(row.returned) },
			{ label: "Day 7 return", value: retentionText(row) },
		]
	}

	return (
		<div className="flex flex-col gap-4">
			<PageHeader title="Domains" />
			<GamePageToolbar
				search={search}
				now={now}
				loading={anyFetching}
				onRefresh={refreshAll}
				onSearchChange={onSearchChange}
			/>

			{search.server !== undefined && (
				<div className="flex flex-wrap items-center gap-2">
					<Button
						variant="ghost"
						size="sm"
						onClick={() => onSearchChange({ server: undefined })}
					>
						Show all servers
					</Button>
				</div>
			)}

			<section className="flex flex-col gap-3">
				<h2 className="text-base font-semibold">New players by domain</h2>
				<CompareToggle
					compare={compare}
					onChange={(next) => onSearchChange({ compare: next })}
				/>
				<GameQueryState
					pending={trendQuery.isPending && !building}
					error={trendQuery.error}
					onRetry={() => void trendQuery.refetch()}
					empty={building || lines.length === 0}
					emptyMessage="No players entered through a domain in this range."
				>
					<div className="grid gap-4 xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
						<TimeSeriesChart
							className="h-72 w-full"
							timestamps={[...timestamps]}
							bucketSeconds={86400}
							from={Math.floor(instants.from.getTime() / 1000)}
							to={Math.floor(instants.to.getTime() / 1000)}
							series={chartLines}
							legend="bottom"
							format={{ id: "number", decimals: 0 }}
							locale={locale}
						/>
						<div className="overflow-x-auto">
							<SummaryTable
								label="Domain"
								rows={summaryRows}
								formatValue={(value) => formatValue(value, "number", 0, locale)}
							/>
						</div>
					</div>
				</GameQueryState>
			</section>

			<section className="flex flex-col gap-3">
				<h2 className="text-base font-semibold">Domains</h2>
				{building ? (
					<p className="text-sm text-muted-foreground">
						Building. Domain counts appear once the history is built.
					</p>
				) : (
					<GameQueryState
						pending={tableQuery.isPending}
						error={tableQuery.error}
						onRetry={() => void tableQuery.refetch()}
						empty={rows.length === 0}
						emptyMessage="No players entered through a domain in this range."
						notices={notices}
					>
						<div className="overflow-x-auto">
							<Table>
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
									</TableRow>
								</TableHeader>
								<TableBody>
									{sortedRows.map((row) => {
										const name = nameOfRow(row)
										return (
											<TableRow
												key={row.label}
												className="cursor-pointer"
												onClick={() => setOpenLabel(row.label)}
											>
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
											</TableRow>
										)
									})}
								</TableBody>
							</Table>
						</div>
					</GameQueryState>
				)}
			</section>

			<RowDrawer
				open={openRow !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setOpenLabel(null)
					}
				}}
				title={openRow ? nameOfRow(openRow).name : ""}
				details={openRow ? detailsOf(openRow) : []}
				action={
					openRow && openRow.kind === "domain" && canEditSettings
						? {
								label: domainsByHost.has(openRow.label)
									? "Edit label"
									: "Add label",
								onSelect: () => setLabelHost(openRow.label),
							}
						: undefined
				}
			/>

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
		</div>
	)
}
