import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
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
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import {
	minecraftVoteSitesQuery,
	type MinecraftVoteSite,
} from "@/lib/queries/vote-sites"
import { isListedVoteSite } from "@/lib/vote-site-form"
import {
	allSites,
	hasVotes,
	voteCountBucketLabels,
	type VoteDepthBucket,
	type VotesSearch,
	voteDepthBucketsOf,
	voteDepthQuery,
	voteSiteLabel,
	voteSiteRowsOf,
	voteSiteRowsQuery,
	voteStreakBucketLabels,
	voteSummaryOf,
	voteSummaryQuery,
} from "@/lib/queries/votes"
import type { GameAnalyticsResponse } from "@/lib/queries/game-analytics"
import { minecraftServersQuery } from "@/lib/queries/servers"
import { shiftTimeRange, type TimeRange } from "@/lib/time-range"
import { VoteComparisonCard } from "./vote-comparison"
import { VoteOverviewCard } from "./vote-overview"
import { VoteSitesSection } from "./vote-sites"
import {
	BarList,
	ListPanel,
	PageColumn,
	PanelGrid,
	TablePanel,
	figure,
	panelTableClassName,
	processingMessage,
} from "./page-kit"
import { ServerSelect, serverOptionsOf } from "./server-select"

type VotesPageProps = {
	projectId: string
	now: number
	search: VotesSearch
	onSearchChange: (patch: Partial<VotesSearch>) => void
	canEditSettings: boolean
}

/**
 * The Votes page: vote totals, daily votes by voters, votes by vote site, the voter and non-voter
 * day 7 comparison, vote depth histograms and the vote site list. Every figure is network-wide,
 * narrowed to one server and optionally one site by the toolbar. A project with no vote sites sees
 * setup in place of the figures.
 *
 * @param props the project, range, URL state and the viewer's settings access
 */
export function VotesPage({
	projectId,
	now,
	search,
	onSearchChange,
	canEditSettings,
}: VotesPageProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const refreshInterval = gameRefreshIntervalMs(search)
	const sitesQuery = useQuery(minecraftVoteSitesQuery(projectId))
	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const listedSites = (sitesQuery.data ?? []).filter(isListedVoteSite)
	const serverOptions = serverOptionsOf([
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	])
	const siteOptions: Record<string, string> = {
		[allSites]: "All sites",
		...Object.fromEntries(
			listedSites.map((site) => [site.site, voteSiteLabel(site)] as const)
		),
	}
	const gameAnalyticsKey = ["projects", projectId, "game-analytics"] as const
	const loading = useIsFetching({ queryKey: gameAnalyticsKey }) > 0
	const noSites = sitesQuery.isSuccess && listedSites.length === 0
	const previousRange = shiftTimeRange(range, "back", new Date(now))

	return (
		<PageColumn>
			<GamePageToolbar
				title="Votes"
				filters={
					<>
						<ServerSelect
							id="votes-server"
							serverId={search.server}
							options={serverOptions}
							onChange={(server) => onSearchChange({ server })}
						/>
						<OptionSelect
							id="votes-site"
							aria-label="Site"
							value={search.site ?? allSites}
							options={siteOptions}
							onValueChange={(next) =>
								onSearchChange({ site: next === allSites ? undefined : next })
							}
						/>
					</>
				}
				comparable
				search={search}
				now={now}
				loading={loading}
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: gameAnalyticsKey })
				}
				onSearchChange={onSearchChange}
			/>
			{noSites ? (
				<VoteSitesSection projectId={projectId} canEdit={canEditSettings} />
			) : (
				<>
					{sitesQuery.isSuccess && (
						<VotesMetrics
							projectId={projectId}
							range={range}
							previousRange={previousRange}
							serverId={search.server}
							site={search.site}
							sites={listedSites}
							compare={search.compare === true}
							refetchInterval={refreshInterval}
							locale={locale}
						/>
					)}
					<VoteSitesSection projectId={projectId} canEdit={canEditSettings} />
				</>
			)}
		</PageColumn>
	)
}

type VotesMetricsProps = {
	projectId: string
	range: TimeRange
	previousRange: TimeRange | null
	serverId: string | undefined
	site: string | undefined
	sites: readonly MinecraftVoteSite[]
	compare: boolean
	refetchInterval: number | false
	locale: string
}

/**
 * The vote figures of the Votes page: headline totals and daily chart, the top sites table, the
 * voter comparison and the vote depth histograms when votes exist and no single site is selected.
 */
function VotesMetrics({
	projectId,
	range,
	previousRange,
	serverId,
	site,
	sites,
	compare,
	refetchInterval,
	locale,
}: VotesMetricsProps) {
	const summaryQuery = useQuery({
		...voteSummaryQuery(projectId, range, serverId, site),
		refetchInterval,
	})
	const siteRowsQuery = useQuery({
		...voteSiteRowsQuery(projectId, range, serverId, site),
		refetchInterval,
	})
	const summary =
		summaryQuery.data === undefined ? null : voteSummaryOf(summaryQuery.data)
	const showDepth = summary !== null && hasVotes(summary) && site === undefined
	const depthQueries = [
		useQuery({
			...voteDepthQuery(
				projectId,
				range,
				serverId,
				"event_count_per_actor_buckets"
			),
			enabled: showDepth,
			refetchInterval,
		}),
		useQuery({
			...voteDepthQuery(
				projectId,
				range,
				serverId,
				"event_streak_days_buckets"
			),
			enabled: showDepth,
			refetchInterval,
		}),
	]
	const siteRows =
		siteRowsQuery.data === undefined
			? []
			: voteSiteRowsOf(siteRowsQuery.data, sites)

	return (
		<>
			<VoteOverviewCard
				projectId={projectId}
				range={range}
				previousRange={previousRange}
				serverId={serverId}
				site={site}
				compare={compare}
				refetchInterval={refetchInterval}
				locale={locale}
			/>
			<PanelGrid columns={2}>
				<TablePanel title="Top sites" className="h-full">
					<GameQueryState
						layout="table"
						pending={siteRowsQuery.isPending}
						error={siteRowsQuery.error}
						onRetry={() => void siteRowsQuery.refetch()}
						empty={siteRows.length === 0}
						emptyMessage="No votes in this range."
					>
						<Table className={panelTableClassName}>
							<caption className="sr-only">
								Votes and voters by vote site
							</caption>
							<TableHeader>
								<TableRow>
									<TableHead scope="col">Site</TableHead>
									<TableHead scope="col" className="text-right">
										Votes
									</TableHead>
									<TableHead scope="col" className="text-right">
										Voters
									</TableHead>
								</TableRow>
							</TableHeader>
							<TableBody>
								{siteRows.map((row) => (
									<TableRow key={row.site}>
										<TableCell className="font-medium">{row.label}</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(row.votes, "number", 0, locale)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(row.voters, "number", 0, locale)}
										</TableCell>
									</TableRow>
								))}
							</TableBody>
						</Table>
					</GameQueryState>
				</TablePanel>
				<VoteComparisonCard
					projectId={projectId}
					range={range}
					serverId={serverId}
					site={site}
					refetchInterval={refetchInterval}
					locale={locale}
				/>
			</PanelGrid>
			{showDepth && (
				<PanelGrid columns={2}>
					<VoteDepthPanel
						title="Votes per voter"
						columnTitle="Votes"
						labels={voteCountBucketLabels}
						query={depthQueries[0]}
						locale={locale}
					/>
					<VoteDepthPanel
						title="Longest voting streak"
						columnTitle="Streak"
						labels={voteStreakBucketLabels}
						query={depthQueries[1]}
						locale={locale}
					/>
				</PanelGrid>
			)}
		</>
	)
}

type VoteDepthPanelProps = {
	title: string
	columnTitle: string
	labels: readonly string[]
	query: {
		data: GameAnalyticsResponse | undefined
		isPending: boolean
		error: unknown
		refetch: () => unknown
	}
	locale: string
}

/** One vote depth histogram panel with its buckets, actor counts and shares. */
function VoteDepthPanel({
	title,
	columnTitle,
	labels,
	query,
	locale,
}: VoteDepthPanelProps) {
	const distribution = query.data?.distribution
	const buckets: VoteDepthBucket[] =
		distribution === undefined ? [] : voteDepthBucketsOf(distribution, labels)
	const building = distribution !== undefined && distribution.status !== "ok"
	return (
		<ListPanel title={title} className="h-full">
			<GameQueryState
				pending={query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				empty={building || buckets.length === 0}
				emptyMessage={building ? processingMessage : "No votes in this range."}
			>
				<BarList
					header={[columnTitle, "Voters", "Share"]}
					rows={buckets.map((bucket) => ({
						key: bucket.label,
						label: bucket.label,
						weight: bucket.actors,
						cells: [
							figure(bucket.actors, "number", 0, locale),
							bucket.share === null
								? "–"
								: formatValue(bucket.share, "percent_unit", 1, locale),
						],
					}))}
				/>
			</GameQueryState>
		</ListPanel>
	)
}
