import type { QueryClient, QueryKey } from "@tanstack/react-query"
import { newPlayerWindows } from "@/lib/games/network-stats"
import { shiftTimeRange, type TimeRange } from "@/lib/format/time-range"
import { isListedVoteSite } from "@/lib/games/vote-site-form"
import {
	actorProfileQuery,
	playerActivityQuery,
} from "@/lib/queries/players/actor-profile"
import { prefetchPageData } from "@/lib/queries/prefetch"
import { actorKindsQuery } from "@/lib/queries/actors"
import {
	domainRangeQuery,
	domainTrendQuery,
} from "@/lib/queries/servers/domain-analytics"
import { minecraftDomainsQuery } from "@/lib/queries/servers/domains"
import {
	type GamePageSearch,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import {
	networkSeriesOptions,
	pinOf,
	presenceQuery,
	presenceQueryKey,
	thirtyDayPeakOptions,
	type PresencePin,
} from "@/lib/queries/servers/network"
import {
	clientBrandProperty,
	clientTemplate,
	clientVersionProperty,
	cohortTemplate,
	dailyTemplate,
	distributionMeasure,
	distributionTemplate,
	isPlayerKindEnabled,
	pingTemplate,
	playerMetric,
	playerQuery,
	playerKind,
	playerScope,
	protocolVersionsQuery,
	sessionTemplate,
} from "@/lib/queries/players/players"
import { playtimeRankingQuery } from "@/lib/queries/players/playtime-ranking"
import { retentionRankingQuery } from "@/lib/queries/players/retention-ranking"
import {
	type RetentionSearch,
	retentionTemplate,
	returnIntervalTemplate,
} from "@/lib/queries/players/retention"
import {
	hasBackendTelemetry,
	isProxySoftware,
	proxyOnlineNowQuery,
	proxyOnlineSeriesQuery,
	proxyHeartbeatEvent,
	serverAnalyticsQuery,
	dailyServerEventTemplate,
	serverGauge,
	serverGaugeSeriesTemplate,
	telemetryMetrics,
	serverTelemetryQuery,
} from "@/lib/queries/servers/server-analytics"
import {
	healthChartsOf,
	worldCharts,
	worldChartQuery,
} from "@/lib/queries/servers/server-health"
import { serverVisitsQuery } from "@/lib/queries/servers/server-visits"
import {
	type MinecraftServer,
	minecraftServersQuery,
} from "@/lib/queries/servers/servers"
import {
	minecraftVoteSitesQuery,
	type MinecraftVoteSite,
} from "@/lib/queries/servers/vote-sites"
import {
	type VotesSearch,
	hasVotes,
	voteDailyQuery,
	voteDepthQuery,
	voteSiteRowsQuery,
	voteSummaryOf,
	voteSummaryQuery,
	voterComparisonQuery,
} from "@/lib/queries/servers/votes"

function pinAt(
	queryClient: QueryClient,
	key: QueryKey
): PresencePin | undefined {
	const response = queryClient.getQueryData<GameAnalyticsResponse>(key)
	return response === undefined ? undefined : pinOf(response)
}

function prefetchWhenPlayersEnabled(
	queryClient: QueryClient,
	projectId: string,
	prefetchPlayers: () => Promise<unknown>
): Promise<void> {
	const kindsOptions = actorKindsQuery(projectId)
	const kindsPrefetch = queryClient.prefetchQuery(kindsOptions)
	const work = (async () => {
		await kindsPrefetch
		const kinds = queryClient.getQueryData(kindsOptions.queryKey)
		if (!kinds || !isPlayerKindEnabled(kinds)) {
			return
		}
		await prefetchPlayers()
	})()
	return Promise.all([kindsPrefetch, work]).then(() => undefined)
}

function prefetchPinnedServerOnline(
	queryClient: QueryClient,
	projectId: string,
	range: TimeRange,
	pin: PresencePin
) {
	return queryClient.prefetchQuery(
		presenceQuery(projectId, {
			template: playerScope(undefined),
			range,
			presence: { measure: "presence_series", group_by: "server" },
			interval: "auto",
			pin,
		})
	)
}

function prefetchTelemetry(
	queryClient: QueryClient,
	projectId: string,
	range: TimeRange,
	shapes: ("latest" | "series")[]
): Promise<unknown>[] {
	return telemetryMetrics.flatMap((metric) =>
		shapes.map((shape) =>
			queryClient.prefetchQuery(
				serverTelemetryQuery(projectId, metric, range, shape)
			)
		)
	)
}

function prefetchPreviousPresence(
	queryClient: QueryClient,
	projectId: string,
	serverId: string | undefined,
	range: TimeRange,
	pin: PresencePin
): Promise<unknown> {
	return queryClient.prefetchQuery(
		presenceQuery(projectId, {
			template: playerScope(serverId),
			range,
			presence: { measure: "presence_series" },
			interval: "auto",
			pin,
		})
	)
}

/**
 * Warms the Network page: the series that pins the page, its pinned activity and ranking cards,
 * and the compact server table's online and tick figures.
 *
 * @param queryClient the route query client
 * @param projectId the project from the route
 * @param search the page search state
 * @param now the epoch milliseconds the page resolves its range at
 */
export function prefetchNetworkPage(
	queryClient: QueryClient,
	projectId: string,
	search: GamePageSearch,
	now: number
): Promise<void> {
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const serverId = search.server
	const compare = search.compare === true
	const seriesOptions = networkSeriesOptions(serverId, range)
	const seriesKey = presenceQueryKey(projectId, seriesOptions)
	const seriesPrefetch = queryClient.prefetchQuery(
		presenceQuery(projectId, seriesOptions)
	)

	const independent: Promise<unknown>[] = [
		seriesPrefetch,
		queryClient.prefetchQuery(minecraftDomainsQuery(projectId)),
		queryClient.prefetchQuery(
			voteSummaryQuery(projectId, range, serverId, undefined)
		),
		queryClient.prefetchQuery(
			voteDailyQuery(projectId, range, serverId, undefined)
		),
		queryClient.prefetchQuery(domainRangeQuery(projectId, range, serverId)),
		...(compare && previousRange !== null
			? [
					queryClient.prefetchQuery(
						voteDailyQuery(projectId, previousRange, serverId, undefined)
					),
					queryClient.prefetchQuery(
						domainTrendQuery(projectId, previousRange, serverId)
					),
				]
			: []),
		queryClient.prefetchQuery(
			playerQuery(
				projectId,
				dailyTemplate([playerMetric.returningActors], serverId),
				range
			)
		),
		queryClient.prefetchQuery(
			playerQuery(
				projectId,
				sessionTemplate(
					[
						playerMetric.sessions,
						playerMetric.sessionsPerActor,
						playerMetric.avgSessionMs,
					],
					serverId
				),
				range
			)
		),
		...prefetchTelemetry(queryClient, projectId, range, ["latest"]),
	]
	const pinned = (async () => {
		await seriesPrefetch
		const pin = pinAt(queryClient, seriesKey)
		if (pin === undefined) {
			return
		}
		const retainedRange = { from: pin.historyFrom, to: pin.asOf }
		const tasks: Promise<unknown>[] = [
			queryClient.prefetchQuery(
				presenceQuery(projectId, thirtyDayPeakOptions(serverId, pin))
			),
			queryClient.prefetchQuery(
				presenceQuery(projectId, {
					template: playerScope(serverId),
					range: retainedRange,
					presence: { measure: "retained_reach" },
					pin,
				})
			),
		]
		const windows = newPlayerWindows(Date.parse(pin.asOf))
		for (const windowRange of [windows.current, windows.previous]) {
			tasks.push(
				queryClient.prefetchQuery(
					presenceQuery(projectId, {
						template: playerScope(serverId),
						range: windowRange,
						presence: { measure: "first_observed_count" },
						pin,
					})
				)
			)
		}
		for (const dimension of ["platform", "country", "join_host"] as const) {
			tasks.push(
				queryClient.prefetchQuery(
					presenceQuery(projectId, {
						template: playerScope(serverId),
						range: retainedRange,
						presence: {
							measure: "acquisition_breakdown",
							membership: "retained",
							limit: 10,
						},
						acquisitionDimension: dimension,
						pin,
					})
				)
			)
		}
		tasks.push(prefetchPinnedServerOnline(queryClient, projectId, range, pin))
		if (compare && previousRange !== null) {
			tasks.push(
				prefetchPreviousPresence(
					queryClient,
					projectId,
					serverId,
					previousRange,
					pin
				)
			)
		}
		await Promise.all(tasks)
	})()

	return Promise.all([...independent, pinned]).then(() => undefined)
}

/**
 * Warms the Servers page: every server's tick and online comparisons, with the pinned per-server
 * online counts so its table and charts render together.
 *
 * @param queryClient the route query client
 * @param projectId the project from the route
 * @param search the page search state
 * @param now the epoch milliseconds the page resolves its range at
 */
export function prefetchServersPage(
	queryClient: QueryClient,
	projectId: string,
	search: GamePageSearch,
	now: number
): Promise<void> {
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const compare = search.compare === true
	const seriesOptions = networkSeriesOptions(undefined, range)
	const seriesKey = presenceQueryKey(projectId, seriesOptions)
	const seriesPrefetch = queryClient.prefetchQuery(
		presenceQuery(projectId, seriesOptions)
	)
	const independent: Promise<unknown>[] = [
		seriesPrefetch,
		...prefetchTelemetry(queryClient, projectId, range, ["latest", "series"]),
	]
	if (compare && previousRange !== null) {
		independent.push(
			...prefetchTelemetry(queryClient, projectId, previousRange, ["series"])
		)
	}
	const pinned = (async () => {
		await seriesPrefetch
		const pin = pinAt(queryClient, seriesKey)
		if (pin === undefined) {
			return
		}
		const tasks = [
			prefetchPinnedServerOnline(queryClient, projectId, range, pin),
		]
		if (compare && previousRange !== null) {
			tasks.push(
				prefetchPinnedServerOnline(queryClient, projectId, previousRange, pin)
			)
		}
		await Promise.all(tasks)
	})()
	return Promise.all([...independent, pinned]).then(() => undefined)
}

/**
 * Warms a server detail page: its online series and visits, health and world charts, sessions and
 * detail sections. The server's software comes from the project's server lists, so a proxy skips
 * backend-only queries instead of requesting figures it does not report.
 *
 * @param queryClient the route query client
 * @param projectId the project from the route
 * @param serverId the server the route names
 * @param search the page search state
 * @param now the epoch milliseconds the page resolves its range at
 */
export function prefetchServerDetailPage(
	queryClient: QueryClient,
	projectId: string,
	serverId: string,
	search: GamePageSearch,
	now: number
): Promise<void> {
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const compare = search.compare === true
	const seriesOptions = networkSeriesOptions(serverId, range)
	const seriesKey = presenceQueryKey(projectId, seriesOptions)
	const prefetchVisits = () =>
		Promise.all([
			queryClient.prefetchQuery(serverVisitsQuery(projectId, serverId, range)),
			queryClient.prefetchQuery(
				serverAnalyticsQuery(
					projectId,
					{
						source: "events",
						event_name: proxyHeartbeatEvent,
						metrics: [{ key: "value", aggregation: "count" }],
					},
					range
				)
			),
			queryClient.prefetchQuery(
				serverAnalyticsQuery(
					projectId,
					{
						source: "metrics",
						metric: serverGauge.online,
						metrics: [{ key: "value", aggregation: "max" }],
						group_by: ["server"],
					},
					range
				)
			),
			queryClient.prefetchQuery(
				serverAnalyticsQuery(
					projectId,
					dailyServerEventTemplate(serverId, "player.quit"),
					range
				)
			),
			queryClient.prefetchQuery(
				serverAnalyticsQuery(
					projectId,
					dailyServerEventTemplate(serverId, "player.death"),
					range
				)
			),
		])
	return (async () => {
		const [active, archived] = await Promise.all([
			queryClient
				.ensureQueryData(minecraftServersQuery(projectId, false))
				.catch(() => [] as MinecraftServer[]),
			queryClient
				.ensureQueryData(minecraftServersQuery(projectId, true))
				.catch(() => [] as MinecraftServer[]),
		])
		const server = [...active, ...archived].find(
			(candidate) => candidate.id === serverId
		)
		if (server === undefined) {
			return
		}
		if (isProxySoftware(server.software)) {
			await Promise.all([
				queryClient.prefetchQuery(proxyOnlineNowQuery(projectId, serverId)),
				queryClient.prefetchQuery(
					proxyOnlineSeriesQuery(projectId, serverId, range)
				),
				...(compare && previousRange !== null
					? [
							queryClient.prefetchQuery(
								proxyOnlineSeriesQuery(projectId, serverId, previousRange)
							),
						]
					: []),
			])
			return
		}
		const seriesPrefetch = queryClient.prefetchQuery(
			presenceQuery(projectId, seriesOptions)
		)
		const visitsPrefetch = prefetchVisits()
		if (hasBackendTelemetry(server.software)) {
			const tasks: Promise<unknown>[] = []
			for (const chart of healthChartsOf(server.software)) {
				for (const line of chart.lines) {
					tasks.push(
						queryClient.prefetchQuery(
							serverAnalyticsQuery(
								projectId,
								serverGaugeSeriesTemplate(
									serverId,
									line.metric,
									line.aggregation
								),
								range
							)
						)
					)
				}
			}
			for (const chart of worldCharts) {
				tasks.push(
					queryClient.prefetchQuery(
						worldChartQuery(projectId, serverId, range, chart)
					)
				)
			}
			await Promise.all(tasks)
		}
		await Promise.all([seriesPrefetch, visitsPrefetch])
		const pin = pinAt(queryClient, seriesKey)
		if (pin === undefined) {
			return
		}
		const pinned: Promise<unknown>[] = []
		for (const dimension of ["platform", "country"] as const) {
			pinned.push(
				queryClient.prefetchQuery(
					presenceQuery(projectId, {
						template: playerScope(serverId),
						range,
						presence: {
							measure: "acquisition_breakdown",
							membership: "window",
							limit: 10,
						},
						acquisitionDimension: dimension,
						pin,
					})
				)
			)
		}
		if (compare && previousRange !== null) {
			pinned.push(
				prefetchPreviousPresence(
					queryClient,
					projectId,
					serverId,
					previousRange,
					pin
				)
			)
		}
		await Promise.all(pinned)
	})()
}

/**
 * Warms the Players page's activity, session and audience views after checking that the project
 * enables the player kind, so a project with players off loads nothing extra.
 *
 * @param queryClient the route query client
 * @param projectId the project from the route
 * @param search the page search state
 * @param now the epoch milliseconds the page resolves its range at
 */
export function prefetchPlayersPage(
	queryClient: QueryClient,
	projectId: string,
	search: GamePageSearch,
	now: number
): Promise<void> {
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const serverId = search.server
	const compare = search.compare === true
	return prefetchWhenPlayersEnabled(queryClient, projectId, async () => {
		const tasks: Promise<unknown>[] = []
		const activityTemplate = dailyTemplate(
			[
				playerMetric.dau,
				playerMetric.newActors,
				playerMetric.returningActors,
				playerMetric.wau,
				playerMetric.mau,
			],
			serverId
		)
		const playtimeTemplate = dailyTemplate(
			[playerMetric.connectedMs, playerMetric.activeMs],
			serverId
		)
		tasks.push(
			queryClient.prefetchQuery(
				playerQuery(projectId, activityTemplate, range)
			),
			queryClient.prefetchQuery(playerQuery(projectId, playtimeTemplate, range))
		)
		if (compare && previousRange !== null) {
			tasks.push(
				queryClient.prefetchQuery(
					playerQuery(projectId, activityTemplate, previousRange)
				),
				queryClient.prefetchQuery(
					playerQuery(projectId, playtimeTemplate, previousRange)
				)
			)
		}
		tasks.push(
			queryClient.prefetchQuery(
				playerQuery(
					projectId,
					sessionTemplate(
						[
							playerMetric.sessions,
							playerMetric.sessionsPerActor,
							playerMetric.avgSessionMs,
							playerMetric.medianSessionMs,
						],
						serverId
					),
					range
				)
			),
			queryClient.prefetchQuery(
				playerQuery(projectId, cohortTemplate(serverId, "platform"), range)
			),
			queryClient.prefetchQuery(
				playerQuery(projectId, cohortTemplate(serverId, "country"), range)
			),
			queryClient.prefetchQuery(
				playtimeRankingQuery(projectId, range, serverId)
			),
			queryClient.prefetchQuery(
				retentionRankingQuery(projectId, range, serverId, "country")
			),
			queryClient.prefetchQuery(
				playerQuery(projectId, pingTemplate(serverId), range)
			),
			queryClient.prefetchQuery(
				playerQuery(
					projectId,
					clientTemplate(serverId, clientVersionProperty),
					range
				)
			),
			queryClient.prefetchQuery(
				playerQuery(
					projectId,
					clientTemplate(serverId, clientBrandProperty),
					range
				)
			),
			queryClient.prefetchQuery(protocolVersionsQuery())
		)
		for (const measure of Object.values(distributionMeasure)) {
			tasks.push(
				queryClient.prefetchQuery(
					playerQuery(projectId, distributionTemplate(measure, serverId), range)
				)
			)
		}
		await Promise.all(tasks)
	})
}

/**
 * Warms the Domains page's trend and table queries and the domain list.
 *
 * @param queryClient the route query client
 * @param projectId the project from the route
 * @param search the page search state
 * @param now the epoch milliseconds the page resolves its range at
 */
export function prefetchDomainsPage(
	queryClient: QueryClient,
	projectId: string,
	search: GamePageSearch,
	now: number
): Promise<void> {
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const tasks: Promise<unknown>[] = [
		queryClient.prefetchQuery(
			domainRangeQuery(projectId, range, search.server)
		),
		queryClient.prefetchQuery(minecraftDomainsQuery(projectId)),
	]
	if (search.compare === true && previousRange !== null) {
		tasks.push(
			queryClient.prefetchQuery(
				domainTrendQuery(projectId, previousRange, search.server)
			)
		)
	}
	return Promise.all(tasks).then(() => undefined)
}

/**
 * Warms the Retention page's cohort matrix, entered cohort count and return interval after
 * checking that the project enables the player kind.
 *
 * @param queryClient the route query client
 * @param projectId the project from the route
 * @param search the page search state
 * @param now the epoch milliseconds the page resolves its range at
 */
export function prefetchRetentionPage(
	queryClient: QueryClient,
	projectId: string,
	search: RetentionSearch,
	now: number
): Promise<void> {
	const range = resolveGameRange(search, now)
	return prefetchWhenPlayersEnabled(queryClient, projectId, async () => {
		await Promise.all([
			queryClient.prefetchQuery(
				playerQuery(projectId, retentionTemplate(search), range)
			),
			queryClient.prefetchQuery(
				playerQuery(projectId, cohortTemplate(search.server), range)
			),
			queryClient.prefetchQuery(
				playerQuery(projectId, returnIntervalTemplate(search.server), range)
			),
		])
	})
}

/**
 * Warms the Votes page's sites list and, when listed sites exist, its summary, daily, site rows,
 * comparison and depth queries.
 *
 * @param queryClient the route query client
 * @param projectId the project from the route
 * @param search the page search state
 * @param now the epoch milliseconds the page resolves its range at
 */
export function prefetchVotesPage(
	queryClient: QueryClient,
	projectId: string,
	search: VotesSearch,
	now: number
): Promise<void> {
	const range = resolveGameRange(search, now)
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const sitesOptions = minecraftVoteSitesQuery(projectId)
	const sitesPrefetch = queryClient.prefetchQuery(sitesOptions)
	const work = (async () => {
		await sitesPrefetch
		const sites = queryClient.getQueryData<MinecraftVoteSite[]>(
			sitesOptions.queryKey
		)
		if (sites === undefined) {
			return
		}
		const listed = sites.filter(isListedVoteSite)
		if (listed.length === 0) {
			return
		}
		const summaryOptions = voteSummaryQuery(
			projectId,
			range,
			search.server,
			search.site
		)
		const summaryPrefetch = queryClient.prefetchQuery(summaryOptions)
		const tasks: Promise<unknown>[] = [
			summaryPrefetch,
			queryClient.prefetchQuery(
				voteDailyQuery(projectId, range, search.server, search.site)
			),
			queryClient.prefetchQuery(
				voteSiteRowsQuery(projectId, range, search.server, search.site)
			),
			queryClient.prefetchQuery(
				voterComparisonQuery(projectId, range, search.server, search.site)
			),
		]
		if (search.compare === true && previousRange !== null) {
			tasks.push(
				queryClient.prefetchQuery(
					voteDailyQuery(projectId, previousRange, search.server, search.site)
				)
			)
		}
		const depth = (async () => {
			await summaryPrefetch
			const summaryResponse = queryClient.getQueryData<GameAnalyticsResponse>(
				summaryOptions.queryKey
			)
			if (
				summaryResponse === undefined ||
				!hasVotes(voteSummaryOf(summaryResponse)) ||
				search.site !== undefined
			) {
				return
			}
			await Promise.all([
				queryClient.prefetchQuery(
					voteDepthQuery(
						projectId,
						range,
						search.server,
						"event_count_per_actor_buckets"
					)
				),
				queryClient.prefetchQuery(
					voteDepthQuery(
						projectId,
						range,
						search.server,
						"event_streak_days_buckets"
					)
				),
			])
		})()
		await Promise.all([...tasks, depth])
	})()
	return Promise.all([sitesPrefetch, work]).then(() => undefined)
}

export async function prefetchActorProfilePage(
	queryClient: QueryClient,
	projectId: string,
	actorId: string,
	range: TimeRange
) {
	await prefetchPageData([
		queryClient.prefetchQuery(
			actorProfileQuery(projectId, playerKind, actorId)
		),
		queryClient.prefetchQuery(playerActivityQuery(projectId, actorId, range)),
		queryClient.prefetchQuery(minecraftServersQuery(projectId, false)),
		queryClient.prefetchQuery(minecraftServersQuery(projectId, true)),
	])
}
