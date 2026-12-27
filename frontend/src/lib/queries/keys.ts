/**
 * Every query key in one place, so readers and invalidations cannot drift apart.
 * Keys nest: invalidating a key also refreshes every key that starts with it, so
 * `orgs()` covers org lists, project lists and member lists.
 */
export const queryKeys = {
	setupStatus: () => ["setup-status"] as const,
	currentUser: () => ["me"] as const,
	twoFactor: () => ["me", "two-factor"] as const,
	accessTokens: () => ["me", "access-tokens"] as const,
	orgs: () => ["orgs"] as const,
	projectTypes: () => ["project-types"] as const,
	orgProjects: (orgId: string) => ["orgs", orgId, "projects"] as const,
	orgMembers: (orgId: string) => ["orgs", orgId, "members"] as const,
	orgInvites: (orgId: string) => ["orgs", orgId, "invites"] as const,
	orgAuditEvents: (orgId: string, filters: unknown) =>
		["orgs", orgId, "audit-events", filters] as const,
	adminMetrics: () => ["admin", "metrics"] as const,
	adminGeo: () => ["admin", "geo"] as const,
	playerSearch: (projectId: string, query: string) =>
		["projects", projectId, "player-search", query] as const,
	project: (projectId: string) => ["projects", projectId] as const,
	actorKinds: (projectId: string) =>
		["projects", projectId, "actor-kinds"] as const,
	actorProfileAll: (projectId: string) =>
		["projects", projectId, "actor-profile"] as const,
	actorProfile: (projectId: string, kind: string, id: string) =>
		[...queryKeys.actorProfileAll(projectId), kind, id] as const,
	playerActivity: (projectId: string, playerId: string, range: unknown) =>
		[
			...queryKeys.actorProfile(projectId, "player", playerId),
			"activity",
			range,
		] as const,
	playtimeRanking: (projectId: string, request: unknown) =>
		["projects", projectId, "playtime-ranking", request] as const,
	retentionRanking: (projectId: string, request: unknown) =>
		["projects", projectId, "retention-ranking", request] as const,
	projectMembers: (projectId: string) =>
		["projects", projectId, "members"] as const,
	projectPack: (projectId: string) => ["projects", projectId, "pack"] as const,
	minecraftServerLists: (projectId: string) =>
		["projects", projectId, "minecraft", "servers"] as const,
	minecraftServers: (projectId: string, archived: boolean) =>
		["projects", projectId, "minecraft", "servers", archived] as const,
	minecraftProtocolVersions: () => ["minecraft", "protocol-versions"] as const,
	minecraftDomains: (projectId: string) =>
		["projects", projectId, "minecraft", "domains"] as const,
	minecraftVoteSites: (projectId: string) =>
		["projects", projectId, "minecraft", "vote-sites"] as const,
	apiKeys: (projectId: string) => ["projects", projectId, "api-keys"] as const,
	dashboards: (projectId: string) =>
		["projects", projectId, "dashboards"] as const,
	dashboard: (projectId: string, dashboardId: string) =>
		["projects", projectId, "dashboards", dashboardId] as const,
	dashboardRevisions: (projectId: string, dashboardId: string) =>
		["projects", projectId, "dashboards", dashboardId, "revisions"] as const,
	dashboardRevision: (
		projectId: string,
		dashboardId: string,
		revisionNumber: number
	) =>
		[
			...queryKeys.dashboardRevisions(projectId, dashboardId),
			revisionNumber,
		] as const,
	eventNames: (projectId: string, prefix: string) =>
		["projects", projectId, "event-names", prefix] as const,
	recentEventCount: (projectId: string) =>
		["projects", projectId, "recent-event-count"] as const,
	propertyKeys: (projectId: string, eventName: string) =>
		["projects", projectId, "property-keys", eventName] as const,
	propertyValues: (
		projectId: string,
		key: string,
		eventName: string,
		prefix: string,
		actorKind: string
	) =>
		[
			"projects",
			projectId,
			"property-values",
			key,
			eventName,
			prefix,
			actorKind,
		] as const,
	projectMetrics: (projectId: string) =>
		["projects", projectId, "metrics"] as const,
	metrics: (projectId: string, prefix: string, limit: number) =>
		["projects", projectId, "metrics", "list", prefix, limit] as const,
	metricLabels: (projectId: string, metric: string) =>
		["projects", projectId, "metrics", metric, "labels"] as const,
	metricLabelValues: (
		projectId: string,
		metric: string,
		key: string,
		prefix: string
	) =>
		["projects", projectId, "metrics", metric, "labels", key, prefix] as const,
	metricCardinality: (projectId: string) =>
		["projects", projectId, "metrics", "cardinality"] as const,
	unusedMetrics: (projectId: string) =>
		["projects", projectId, "metrics", "unused"] as const,
	metricDataPreview: (projectId: string, selection: unknown) =>
		["projects", projectId, "metrics", "data-preview", selection] as const,
	overviewDashboard: (projectId: string) =>
		["projects", projectId, "overview-dashboard"] as const,
	dashboardPanels: (projectId: string, scopeKey: string) =>
		["projects", projectId, "panels", scopeKey] as const,
	gameAnalyticsAll: (projectId: string) =>
		["projects", projectId, "game-analytics"] as const,
	gameAnalytics: (projectId: string, request: unknown) =>
		[...queryKeys.gameAnalyticsAll(projectId), request] as const,
	panel: (
		projectId: string,
		scopeKey: string,
		panelId: string,
		query: unknown,
		from: string,
		to: string
	) =>
		[
			...queryKeys.dashboardPanels(projectId, scopeKey),
			panelId,
			query,
			from,
			to,
		] as const,
}
