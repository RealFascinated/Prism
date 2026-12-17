import { setupSession } from "../lib/auth.js";
import { param, project } from "../lib/config.js";
import { sendJson } from "../lib/http.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, track } from "../lib/thresholds.js";

/** The metadata calls the query builder and dashboard pages make, plus the admin metrics dashboard. */
const CONCURRENCY = param("BENCH_VUS", 8, 2);
const DURATION_SECONDS = param("BENCH_DURATION", 60, 10);

const ENDPOINTS = {
	properties: (projectId) => `/api/v1/projects/${projectId}/properties?limit=200`,
	properties_for_event: (projectId) => `/api/v1/projects/${projectId}/properties?event_name=page_view`,
	values_low_cardinality: (projectId) => `/api/v1/projects/${projectId}/properties/country/values?limit=50`,
	values_prefix: (projectId) => `/api/v1/projects/${projectId}/properties/account_name/values?prefix=account-1&limit=20`,
	event_names: (projectId) => `/api/v1/projects/${projectId}/event-names`,
	event_names_prefix: (projectId) => `/api/v1/projects/${projectId}/event-names?prefix=pa`,
	overview_dashboard: (projectId) => `/api/v1/projects/${projectId}/overview-dashboard`,
	admin_metrics: () => "/api/v1/admin/metrics",
};
const NAMES = Object.keys(ENDPOINTS);

export const options = {
	scenarios: {
		metadata: { executor: "constant-vus", vus: CONCURRENCY, duration: `${DURATION_SECONDS}s`, gracefulStop: "10s" },
	},
	thresholds: track(HTTP_METRICS, NAMES.map((endpoint) => ({ scenario: "metadata", endpoint }))),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

export const setup = setupSession;

export default function (session) {
	const endpoint = NAMES[(__ITER + __VU) % NAMES.length];
	sendJson("GET", ENDPOINTS[endpoint](project().id), undefined, session, { tags: { endpoint } });
}

export const handleSummary = writeSummary;
