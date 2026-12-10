import exec from "k6/execution";
import { setupSession } from "../lib/auth.js";
import { param, project } from "../lib/config.js";
import { sendBatch } from "../lib/ingest.js";
import { ALL_SHAPES, timeWindow } from "../lib/queries.js";
import { sendJson } from "../lib/http.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, track } from "../lib/thresholds.js";

/**
 * A realistic mix at a fixed total request rate: 80% ingest batches, 15% dashboard queries, 5% light reads standing
 * in for CRUD and session traffic. Defaults to 10 minutes; use the runner's server stats to see the load it creates.
 */
const TOTAL_RATE = param("BENCH_RATE", 200, 20);
const DURATION_SECONDS = param("BENCH_DURATION", 600, 10);
const BATCH_SIZE = param("BENCH_BATCH_SIZE", 100);
const QUERY_RANGES = ["1h", "24h", "7d"];
const SHAPE_NAMES = Object.keys(ALL_SHAPES);
const LIGHT_READS = ["/auth/me", "/orgs", "/projects/{id}/dashboards", "/projects/{id}/event-names"];

function arrivalScenario(execName, share) {
	return {
		executor: "constant-arrival-rate",
		exec: execName,
		rate: Math.max(1, Math.round(TOTAL_RATE * share)),
		timeUnit: "1s",
		duration: `${DURATION_SECONDS}s`,
		preAllocatedVUs: 50,
		maxVUs: 1000,
		gracefulStop: "30s",
	};
}

export const options = {
	scenarios: {
		ingest: arrivalScenario("ingest", 0.8),
		query: arrivalScenario("query", 0.15),
		light: arrivalScenario("light", 0.05),
	},
	thresholds: track(
		HTTP_METRICS,
		["ingest", "query", "light"].map((scenario) => ({ scenario })),
	),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

export const setup = setupSession;

export function ingest() {
	sendBatch({ batchSize: BATCH_SIZE, apiKey: project().secretKey });
}

export function query(session) {
	const shapeName = SHAPE_NAMES[exec.scenario.iterationInTest % SHAPE_NAMES.length];
	const rangeName = QUERY_RANGES[Math.floor(Math.random() * QUERY_RANGES.length)];
	sendJson("POST", `/api/v1/projects/${project().id}/query`, ALL_SHAPES[shapeName](timeWindow(rangeName)), session);
}

export function light(session) {
	const path = LIGHT_READS[exec.scenario.iterationInTest % LIGHT_READS.length];
	sendJson("GET", `/api/v1${path.replace("{id}", project().id)}`, undefined, session);
}

export const handleSummary = writeSummary;
export default ingest;
