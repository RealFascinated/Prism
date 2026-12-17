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
import {
	isListedDomain,
	type ListedDomain,
	withListedDomains,
} from "@/lib/domain-form"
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
import { DomainDialog, DomainRemoveDialog } from "./domain-dialog"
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

/** The dialog open on the page: adding a domain for a host, or editing a listed domain. */
type DomainDialogTarget =
	{ kind: "add"; host: string } | { kind: "edit"; domainId: string }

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
 * The Domains page: the listed join domains with their new players and each domain's day 7 return,
 * plus the chart over the range. Only listed domains are recorded on joins; hosts with older history
 * that are not listed show as "Not listed" and can be added. Figures are network-wide, narrowed to one
 * server when the URL names it. Unknown figures show as a dash, and a domain whose day 7 has not
 * settled shows as pending.
 *
 * @param props the project, the page range, URL state from the route and the viewer's settings access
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
	const [dialogTarget, setDialogTarget] = useState<DomainDialogTarget | null>(
		null
	)
	const [removingId, setRemovingId] = useState<string | null>(null)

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
	const listedDomains: ListedDomain[] = (domainsQuery.data ?? []).filter(
		isListedDomain
	)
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
	const editedDomain =
		dialogTarget?.kind === "edit"
			? listedDomains.find((domain) => domain.id === dialogTarget.domainId)
			: undefined
	const removingDomain = listedDomains.find(
		(domain) => domain.id === removingId
	)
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

			{hasNoDomains ? (
				<DomainsEmptyPanel
					canEditSettings={canEditSettings}
					onAdd={() => setDialogTarget({ kind: "add", host: "" })}
				/>
			) : (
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
			)}

			<TablePanel
				title="Domains"
				action={
					canEditSettings && !hasNoDomains ? (
						<Button
							size="sm"
							onClick={() => setDialogTarget({ kind: "add", host: "" })}
						>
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
									{sortHeader("eligible", "Eligible")}
								</TableHead>
								<TableHead className="text-right">
									{sortHeader("returned", "Returned")}
								</TableHead>
								<TableHead className="text-right">
									{sortHeader("retention", "Day 7 return")}
								</TableHead>
								{canEditSettings && (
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
											{figure(row.eligible)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(row.returned)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{retentionText(row)}
										</TableCell>
										{canEditSettings && (
											<TableCell className="w-0 text-right whitespace-nowrap">
												{listed !== undefined && (
													<>
														<Button
															variant="ghost"
															size="sm"
															onClick={() =>
																setDialogTarget({
																	kind: "edit",
																	domainId: listed.id,
																})
															}
														>
															Edit
														</Button>
														<Button
															variant="ghost"
															size="sm"
															onClick={() => setRemovingId(listed.id)}
														>
															Remove
														</Button>
													</>
												)}
												{unlisted && (
													<Button
														variant="ghost"
														size="sm"
														onClick={() =>
															setDialogTarget({ kind: "add", host: row.label })
														}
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

			{dialogTarget?.kind === "add" && (
				<DomainDialog
					key={`add-${dialogTarget.host}`}
					projectId={projectId}
					initialHost={dialogTarget.host}
					onOpenChange={(open) => {
						if (!open) {
							setDialogTarget(null)
						}
					}}
				/>
			)}
			{editedDomain !== undefined && (
				<DomainDialog
					key={editedDomain.id}
					projectId={projectId}
					domain={editedDomain}
					onOpenChange={(open) => {
						if (!open) {
							setDialogTarget(null)
						}
					}}
				/>
			)}
			{removingDomain !== undefined && (
				<DomainRemoveDialog
					key={removingDomain.id}
					projectId={projectId}
					domain={removingDomain}
					onOpenChange={(open) => {
						if (!open) {
							setRemovingId(null)
						}
					}}
				/>
			)}
		</PageColumn>
	)
}

/**
 * The chart area of a project with no join domains: a prompt to list the first one. Viewers who
 * cannot change settings see the prompt without the button.
 *
 * @param props.canEditSettings whether the viewer may add a domain
 * @param props.onAdd opens the add dialog
 */
function DomainsEmptyPanel({
	canEditSettings,
	onAdd,
}: {
	canEditSettings: boolean
	onAdd: () => void
}) {
	return (
		<ChartPanel size="main">
			<div className="flex h-full flex-col items-center justify-center gap-4 text-center">
				<p className="text-muted-foreground">
					Add the domains players join through
				</p>
				{canEditSettings && <Button onClick={onAdd}>Add domain</Button>}
			</div>
		</ChartPanel>
	)
}
