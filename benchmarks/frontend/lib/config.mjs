import { readFileSync } from "node:fs"

export const BASE_URL = process.env.BENCH_BASE_URL ?? "https://127.0.0.1:4443"
export const API_URL = process.env.BENCH_API_URL ?? "http://127.0.0.1:18080"
export const OUT_DIR = process.env.BENCH_OUT ?? "/mnt/data/liam/claude/temp/frontend-bench"
export const CHROMIUM = process.env.CHROMIUM ?? "/usr/bin/chromium"
const seedFile = `${process.env.BENCH_DIR ?? "/mnt/data/liam/claude/temp/bench-fe"}/seed.json`
const seed = JSON.parse(readFileSync(seedFile, "utf8"))
export const ADMIN = seed.admin
export const ORG_SLUG = "bench"
export const PROJECT_SLUG = "bench-large"
export const IDS = JSON.parse(readFileSync(new URL("./ids.json", import.meta.url), "utf8"))

export const PATHS = {
	login: "/login",
	orgs: "/",
	projects: `/${ORG_SLUG}`,
	overview: `/${ORG_SLUG}/${PROJECT_SLUG}`,
	dashboard: `/${ORG_SLUG}/${PROJECT_SLUG}/dashboards/${IDS.heavyId}`,
	dashboardRefresh: `/${ORG_SLUG}/${PROJECT_SLUG}/dashboards/${IDS.refreshId}`,
	dashboardSmall: `/${ORG_SLUG}/${PROJECT_SLUG}/dashboards/${IDS.smallId}`,
	metrics: `/${ORG_SLUG}/${PROJECT_SLUG}/metrics`,
	metricDetail: `/${ORG_SLUG}/${PROJECT_SLUG}/metrics/http_requests_total`,
	projectSettings: `/${ORG_SLUG}/${PROJECT_SLUG}/settings`,
	orgSettings: `/${ORG_SLUG}/settings`,
	account: "/account",
	accessTokens: "/access-tokens",
	adminMetrics: "/admin/metrics",
}

/** Number of data (non-row) panels in the Heavy dashboard. */
export const HEAVY_DATA_PANELS = 42

const KBPS = 1000 / 8
export const PROFILES = {
	desktop: { name: "desktop", width: 1440, height: 900, deviceScaleFactor: 1, mobile: false, cpu: 1, network: null },
	mobile: {
		name: "mobile",
		width: 390,
		height: 844,
		deviceScaleFactor: 2,
		mobile: true,
		cpu: 4,
		network: { latency: 150, downloadThroughput: 1600 * KBPS, uploadThroughput: 750 * KBPS },
	},
	slow: {
		name: "slow",
		width: 390,
		height: 844,
		deviceScaleFactor: 2,
		mobile: true,
		cpu: 6,
		network: { latency: 400, downloadThroughput: 400 * KBPS, uploadThroughput: 400 * KBPS },
	},
}
